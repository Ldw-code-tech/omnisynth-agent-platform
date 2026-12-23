<template>
  <div v-if="loading" class="loading-wrap panel">
    <a-spin :size="26" />
    <span class="muted">正在加载工作流…</span>
  </div>

  <div v-else-if="wf" class="editor">
    <!-- 顶栏：流程信息 + 保存 / 运行 / 发布 / DSL / 撤销重做 / 缩放 -->
    <div class="panel ed-top">
      <div class="row gap8 wrap">
        <a-button size="small" @click="backToList">
          <template #icon><icon-left /></template>返回
        </a-button>
        <b class="wf-name">{{ wf.name }}</b>
        <span class="chip primary">{{ wf.version }}</span>
        <span class="chip" :class="statusClass(wf.status)">{{ wf.status }}</span>
        <span class="small muted">{{ nodes.length }} 节点 · {{ edges.length }} 连线</span>
      </div>

      <div class="tools">
        <a-button size="small" :disabled="!undoStack.length" @click="undo">
          <template #icon><icon-refresh /></template>撤销
        </a-button>
        <a-button size="small" :disabled="!redoStack.length" @click="redo">
          <template #icon><icon-sync /></template>重做
        </a-button>
        <a-tooltip content="缩小">
          <a-button size="small" @click="zoomOut({ duration: 160 })">
            <template #icon><icon-minus /></template>
          </a-button>
        </a-tooltip>
        <a-tooltip content="放大">
          <a-button size="small" @click="zoomIn({ duration: 160 })">
            <template #icon><icon-plus /></template>
          </a-button>
        </a-tooltip>
        <a-tooltip content="适应画布">
          <a-button size="small" @click="fitCanvas">
            <template #icon><icon-fullscreen /></template>
          </a-button>
        </a-tooltip>
        <a-button size="small" @click="autoLayout">自动布局</a-button>
        <a-button size="small" @click="versionsVisible = true">
          <template #icon><icon-history /></template>版本
        </a-button>
        <a-button size="small" :disabled="!canEdit" :loading="saving" @click="saveNewVersion">
          <template #icon><icon-save /></template>保存新版本
        </a-button>
        <a-button size="small" type="primary" :disabled="!canEdit" :loading="saving" @click="save">保存</a-button>
        <a-button size="small" :loading="running" @click="runTrial">
          <template #icon><icon-play-arrow /></template>试运行
        </a-button>
        <!-- 真实执行状态：接入后端运行引擎后展示进度与取消入口 -->
        <span v-if="execution" class="chip" :class="execChipClass(execution.status)">
          {{ execution.statusText }} · {{ execution.progress }}%
        </span>
        <a-button
          v-if="execution && (execution.status === 'RUNNING' || execution.status === 'WAITING_HITL')"
          size="small"
          status="danger"
          @click="cancelRun"
        >取消执行</a-button>
        <a-popconfirm
          v-if="canEdit"
          content="提交后进入待审核，由平台管理员审批；通过后进入灰度"
          @ok="submitReview"
        >
          <a-button size="small" type="primary" status="success">提交审核</a-button>
        </a-popconfirm>
        <a-popconfirm
          v-if="wf.status === '灰度中'"
          content="确认全量发布？发布后流程状态变为「已上线」"
          @ok="publishWorkflow"
        >
          <a-button size="small" type="primary" status="success">全量发布</a-button>
        </a-popconfirm>
        <a-button
          v-if="wf.status === '灰度中' || wf.status === '已上线'"
          size="small"
          status="warning"
          @click="offlineWorkflow"
        >下线</a-button>
        <a-button size="small" @click="openExport">
          <template #icon><icon-export /></template>导出 DSL
        </a-button>
        <a-button size="small" @click="openImport">
          <template #icon><icon-import /></template>导入 DSL
        </a-button>
      </div>
    </div>

    <div v-if="wf.status === '待审核'" class="ed-notice">
      已提交审核，等待平台管理员在「我的工作 → 我的审批」处理；审核通过后进入灰度，驳回则退回草稿。
    </div>

    <div class="ed-main">
      <!-- 左侧节点库：七类节点，点击或拖拽到画布添加 -->
      <aside class="panel lib">
        <div class="panel-h">
          <b>节点库</b>
          <span class="small muted">点击 / 拖拽添加</span>
        </div>
        <div class="lib-body">
          <div
            v-for="item in palette"
            :key="item.kind"
            class="lib-item"
            draggable="true"
            @dragstart="onDragStart($event, item.kind)"
            @click="addNode(item.kind)"
          >
            <span class="lib-ic" :style="{ background: item.bg, color: item.color }">
              <component :is="item.icon" />
            </span>
            <div class="flex1">
              <b>{{ item.label }}</b>
              <div class="small muted">{{ item.desc }}</div>
            </div>
            <icon-plus class="muted" />
          </div>
        </div>
        <div class="lib-tip">
          拖动节点右侧圆点到目标节点左侧圆点即可连线；选中节点后按 Delete 键可删除。
        </div>
      </aside>

      <!-- 中间画布 + 底部可折叠执行日志 -->
      <div class="canvas-col">
        <div class="canvas-wrap" @drop="onDrop" @dragover.prevent>
          <VueFlow
            v-model:nodes="nodes"
            v-model:edges="edges"
            class="flow"
            :delete-key-code="null"
            :min-zoom="0.2"
            :max-zoom="2.5"
            :snap-to-grid="true"
            :snap-grid="snapGrid"
            @connect="onConnect"
            @node-click="onNodeClick"
            @pane-click="selectedId = null"
          >
            <!-- 自定义节点：左边框按节点类型着色，标题旁显示运行状态点 -->
            <template #node-trigger="p">
              <div class="wf-node node-card" :class="{ selected: p.selected }" :style="{ borderLeftColor: colorOf('trigger') }">
                <Handle type="target" :position="Position.Left" />
                <div class="nt"><span class="st-dot" :class="p.data.status"></span><span class="nt-label">{{ p.data.label }}</span></div>
                <div class="ns">触发器 · {{ statusText(p.data.status) }}</div>
                <Handle type="source" :position="Position.Right" />
              </div>
            </template>
            <template #node-agent="p">
              <div class="wf-node node-card" :class="{ selected: p.selected }" :style="{ borderLeftColor: colorOf('agent') }">
                <Handle type="target" :position="Position.Left" />
                <div class="nt"><span class="st-dot" :class="p.data.status"></span><span class="nt-label">{{ p.data.label }}</span></div>
                <div class="ns">智能体 · {{ statusText(p.data.status) }}</div>
                <Handle type="source" :position="Position.Right" />
              </div>
            </template>
            <template #node-model="p">
              <div class="wf-node node-card" :class="{ selected: p.selected }" :style="{ borderLeftColor: colorOf('model') }">
                <Handle type="target" :position="Position.Left" />
                <div class="nt"><span class="st-dot" :class="p.data.status"></span><span class="nt-label">{{ p.data.label }}</span></div>
                <div class="ns">大模型 · {{ statusText(p.data.status) }}</div>
                <Handle type="source" :position="Position.Right" />
              </div>
            </template>
            <template #node-tool="p">
              <div class="wf-node node-card" :class="{ selected: p.selected }" :style="{ borderLeftColor: colorOf('tool') }">
                <Handle type="target" :position="Position.Left" />
                <div class="nt"><span class="st-dot" :class="p.data.status"></span><span class="nt-label">{{ p.data.label }}</span></div>
                <div class="ns">工具 · {{ statusText(p.data.status) }}</div>
                <Handle type="source" :position="Position.Right" />
              </div>
            </template>
            <template #node-control="p">
              <div class="wf-node node-card" :class="{ selected: p.selected }" :style="{ borderLeftColor: colorOf('control') }">
                <Handle type="target" :position="Position.Left" />
                <div class="nt"><span class="st-dot" :class="p.data.status"></span><span class="nt-label">{{ p.data.label }}</span></div>
                <div class="ns">控制 · {{ statusText(p.data.status) }}</div>
                <Handle type="source" :position="Position.Right" />
              </div>
            </template>
            <template #node-hitl="p">
              <div class="wf-node node-card" :class="{ selected: p.selected }" :style="{ borderLeftColor: colorOf('hitl') }">
                <Handle type="target" :position="Position.Left" />
                <div class="nt"><span class="st-dot" :class="p.data.status"></span><span class="nt-label">{{ p.data.label }}</span></div>
                <div class="ns">人工确认 · {{ statusText(p.data.status) }}</div>
                <Handle type="source" :position="Position.Right" />
              </div>
            </template>
            <template #node-output="p">
              <div class="wf-node node-card" :class="{ selected: p.selected }" :style="{ borderLeftColor: colorOf('output') }">
                <Handle type="target" :position="Position.Left" />
                <div class="nt"><span class="st-dot" :class="p.data.status"></span><span class="nt-label">{{ p.data.label }}</span></div>
                <div class="ns">输出 · {{ statusText(p.data.status) }}</div>
                <Handle type="source" :position="Position.Right" />
              </div>
            </template>

            <Background :gap="18" :size="1" pattern-color="#e5e6eb" />
            <Controls />
            <MiniMap />
          </VueFlow>
        </div>

        <div class="panel log-panel">
          <div class="log-h" @click="logVisible = !logVisible">
            <icon-play-arrow v-if="!running" :size="13" />
            <a-spin v-else :size="13" />
            <b>执行日志</b>
            <span class="small muted">{{ logs.length }} 条</span>
            <a-link v-if="logs.length" style="margin-left: auto" @click.stop="logs = []">清空</a-link>
            <icon-down v-if="logVisible" class="muted" />
            <icon-right v-else class="muted" />
          </div>
          <div v-show="logVisible" class="log-body">
            <div v-if="!logs.length" class="small muted">暂无执行日志，点击「试运行」查看节点流转。</div>
            <div v-for="(item, i) in logs" :key="i" class="log-line" :class="item.level">
              <span class="log-time">{{ item.time }}</span>
              <span class="log-text">{{ item.text }}</span>
            </div>
          </div>
        </div>
      </div>

      <!-- 右侧属性面板：按节点类型渲染配置字段 -->
      <aside class="panel prop">
        <div class="panel-h">
          <b>节点属性</b>
          <span v-if="selectedNode" class="chip primary">{{ kindLabel(selectedKind) }}</span>
        </div>

        <div v-if="!selectedNode" class="empty-box">
          <icon-settings :size="24" />
          <div class="mt8">点击画布中的节点查看并编辑属性</div>
        </div>

        <div v-else class="prop-body">
          <a-form :model="selectedConfig" layout="vertical">
            <a-form-item label="节点名称">
              <a-input v-model="selectedLabel" placeholder="请输入节点名称" />
            </a-form-item>
            <a-form-item label="节点 ID">
              <a-input :model-value="selectedNode?.id" readonly class="mono" />
            </a-form-item>

            <template v-if="selectedKind === 'trigger'">
              <a-form-item label="触发方式">
                <a-select v-model="selectedConfig.triggerType" placeholder="选择触发方式">
                  <a-option value="手动">手动</a-option>
                  <a-option value="定时">定时</a-option>
                  <a-option value="Webhook">Webhook</a-option>
                  <a-option value="事件">事件</a-option>
                </a-select>
              </a-form-item>
              <a-form-item v-if="selectedConfig.triggerType === '定时'" label="调度表达式">
                <a-input v-model="selectedConfig.schedule" placeholder="Quartz Cron，如 0 0 9 ? * MON-FRI" />
                <div class="trigger-preview">
                  <a-button size="mini" :loading="triggerPreviewing" @click="previewTriggerCron">预览下次执行</a-button>
                  <a-tag v-for="(t, i) in triggerPreview" :key="i" size="small" color="arcoblue">{{ t }}</a-tag>
                </div>
                <p class="muted small">保存后自动创建定时调度任务，按表达式准点触发工作流</p>
              </a-form-item>
            </template>

            <a-form-item v-if="selectedKind === 'agent'" label="智能体名称">
              <a-input v-model="selectedConfig.agentName" placeholder="选择或填写智能体名称" />
            </a-form-item>

            <a-form-item v-if="selectedKind === 'model'" label="模型">
              <a-input v-model="selectedConfig.model" placeholder="如 DeepSeek-V3 / Qwen-Max" />
            </a-form-item>

            <a-form-item v-if="selectedKind === 'tool'" label="工具 / 服务">
              <a-input v-model="selectedConfig.service" placeholder="如 meeting.getReceiptStatus" />
            </a-form-item>

            <template v-if="selectedKind === 'knowledge'">
              <a-form-item label="知识库 ID">
                <a-input v-model="selectedConfig.knowledgeBaseIds" placeholder="如 kb-1,kb-2（逗号分隔）" />
              </a-form-item>
              <a-form-item label="检索问题">
                <a-input v-model="selectedConfig.query" placeholder="留空则取执行入参中的 query/question" />
              </a-form-item>
              <a-form-item label="TopK">
                <a-input-number v-model="selectedConfig.topK" :min="1" :max="20" style="width: 100%" />
              </a-form-item>
            </template>

            <a-form-item v-if="selectedKind === 'control'" label="条件表达式">
              <a-input v-model="selectedConfig.expression" placeholder="如 未回执人数 > 0" />
            </a-form-item>

            <template v-if="selectedKind === 'hitl'">
              <a-form-item label="确认角色">
                <a-input v-model="selectedConfig.confirmRole" placeholder="如 会议发起人" />
              </a-form-item>
              <a-form-item label="确认超时（分钟）">
                <a-input-number v-model="selectedConfig.timeout" :min="1" :max="1440" style="width: 100%" />
              </a-form-item>
              <a-form-item label="超时升级至">
                <a-input v-model="selectedConfig.escalateTo" placeholder="如 团队负责人" />
              </a-form-item>
            </template>

            <a-form-item v-if="selectedKind === 'output'" label="输出渠道">
              <a-select v-model="selectedConfig.channel" placeholder="选择输出渠道">
                <a-option value="企业微信">企业微信</a-option>
                <a-option value="邮件">邮件</a-option>
                <a-option value="短信">短信</a-option>
                <a-option value="飞书">飞书</a-option>
                <a-option value="Webhook">Webhook</a-option>
              </a-select>
            </a-form-item>

            <a-form-item label="运行状态">
              <span class="chip" :class="statusChipClass(selectedNode?.data.status)">
                <span class="dot"></span>{{ statusText(selectedNode?.data.status) }}
              </span>
            </a-form-item>
          </a-form>

          <a-button status="danger" long @click="deleteSelected">
            <template #icon><icon-delete /></template>删除节点
          </a-button>
        </div>
      </aside>
    </div>
  </div>

  <div v-else class="panel empty-box mt16">未找到该工作流，请返回列表重新选择。</div>

  <!-- 版本抽屉 -->
  <a-drawer v-model:visible="versionsVisible" title="版本历史" :width="380" :footer="false">
    <div class="version-tip small muted">保存新版本会自增次版本号并写入版本链，供对比与回滚使用。</div>
    <div v-for="(v, i) in (wf?.versions || [])" :key="v.version + v.savedAt" class="ver-item">
      <div class="row between">
        <div class="row gap6">
          <b>{{ v.version }}</b>
          <span v-if="i === 0" class="chip success">当前</span>
        </div>
        <span class="small muted">{{ v.savedAt }}</span>
      </div>
      <div class="small muted mt8">{{ v.operator }} · {{ v.note }}</div>
      <div class="row gap8 mt8">
        <a-button size="mini" @click="viewVersionSnapshot(v.version)">查看快照</a-button>
        <a-button
          v-if="previousVersion(i)"
          size="mini"
          @click="compareVersion(v.version, previousVersion(i))"
        >与上一版对比</a-button>
        <a-button
          v-if="i > 0"
          size="mini" status="warning"
          :loading="rollingBack"
          @click="rollbackVersion(v.version)"
        >回滚到此版本</a-button>
      </div>
    </div>
  </a-drawer>

  <!-- 版本快照：指定版本的完整节点与连线留痕 -->
  <a-modal v-model:visible="snapshotVisible" title="版本快照" :width="680" :footer="false">
    <template v-if="versionSnapshot">
      <div class="row gap6 wrap mb8">
        <span class="chip primary mono">{{ versionSnapshot.version }}</span>
        <span class="chip">{{ versionSnapshot.savedAt }}</span>
        <span class="chip">{{ versionSnapshot.operator }}</span>
        <span class="chip">{{ versionSnapshot.nodes.length }} 节点 · {{ versionSnapshot.edges.length }} 连线</span>
      </div>
      <div class="small muted mb8">{{ versionSnapshot.note || '—' }}</div>
      <b class="small">节点清单</b>
      <div class="row gap6 wrap mt4">
        <span v-for="n in versionSnapshot.nodes" :key="n.id" class="chip">
          {{ n.label || n.id }}<em class="muted">（{{ n.type }}）</em>
        </span>
        <span v-if="!versionSnapshot.nodes.length" class="small muted">无</span>
      </div>
      <b class="small" style="display: block; margin-top: 12px">连线清单</b>
      <div class="row gap6 wrap mt4">
        <span v-for="e in versionSnapshot.edges" :key="e.id" class="chip mono">
          {{ e.source }} → {{ e.target }}<template v-if="e.label">（{{ e.label }}）</template>
        </span>
        <span v-if="!versionSnapshot.edges.length" class="small muted">无</span>
      </div>
    </template>
  </a-modal>

  <!-- 版本对比：展示节点与连线差异 -->
  <a-modal v-model:visible="diffVisible" title="版本对比" :width="640" :footer="false">
    <template v-if="diffResult">
      <div class="notice info">{{ diffResult.summary }}</div>
      <div v-for="group in diffGroups" :key="group.label" class="mt8">
        <b class="small">{{ group.label }}</b>
        <div class="row gap6 wrap mt4">
          <span v-for="item in group.items" :key="item" class="chip">{{ item }}</span>
          <span v-if="!group.items.length" class="small muted">无</span>
        </div>
      </div>
    </template>
  </a-modal>

  <!-- DSL 导出：YAML 契约，可直接复制给后端或版本库 -->
  <a-modal v-model:visible="dslVisible" title="导出 DSL（YAML）" :width="720" :footer="false">
    <div class="small muted mb8">
      契约：{ name, version, nodes[{ id, type, label, x, y, config }], edges[{ id, source, target, label }] }
    </div>
    <a-textarea :model-value="dslText" :rows="16" readonly class="mono" />
    <div class="row gap8" style="justify-content: flex-end; margin-top: 12px">
      <a-button @click="dslVisible = false">关闭</a-button>
      <a-button type="primary" @click="copyDsl">复制</a-button>
    </div>
  </a-modal>

  <!-- DSL 导入：支持 YAML / JSON，校验 nodes、edges 后替换画布 -->
  <a-modal v-model:visible="importVisible" title="导入 DSL" :width="720" @ok="applyImport">
    <div class="small muted mb8">粘贴 YAML 或 JSON，需包含 nodes / edges 数组；导入后将替换当前画布内容。</div>
    <a-textarea
      v-model="importText"
      :rows="14"
      class="mono"
      placeholder="version: v1.0&#10;nodes:&#10;  - id: start&#10;    type: trigger&#10;    label: 手动触发&#10;    x: 120&#10;    y: 160&#10;    config: {}"
    />
  </a-modal>

  <!-- 人工确认弹窗：真实执行到 HITL 节点时强制弹出，未确认不推进下游 -->
  <a-modal
    v-model:visible="hitlVisible"
    title="人工确认"
    :width="540"
    :closable="false"
    :mask-closable="false"
    :footer="false"
  >
    <div v-if="currentHitl" class="hitl-box">
      <div class="hitl-title">{{ currentHitl.title }}</div>
      <div class="small muted mt8">
        风险等级 <b :class="currentHitl.risk === '高' ? 'danger-text' : ''">{{ currentHitl.risk }}</b>
        · 截止 {{ currentHitl.deadline }}
      </div>
      <div class="hitl-payload mono small">{{ currentHitl.payload }}</div>
      <a-textarea v-model="hitlOpinion" :rows="3" placeholder="填写确认意见（可选，将写入审计日志）" />
      <div class="row gap8" style="justify-content: flex-end; margin-top: 12px">
        <a-button status="danger" :loading="hitlSubmitting" @click="submitHitl(false)">驳回并终止</a-button>
        <a-button type="primary" :loading="hitlSubmitting" @click="submitHitl(true)">确认通过并继续</a-button>
      </div>
    </div>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 工作流可视化编排（DAG 编辑器）
 * ------------------------------------------------------------------
 * 双向映射：
 * - 领域模型 FlowNode { id, type, label, x, y, config } ↔ Vue Flow Node
 *   { id, type, position: {x,y}, data: { label, config, status } }；
 * - 领域模型 FlowEdge { id, source, target, label } ↔ Vue Flow Edge（此处补 smoothstep 与箭头样式）。
 * 保存时只回写领域字段，运行状态（status）属于编辑器运行态，不进入工作流 DSL。
 *
 * HITL 停点：
 * - 试运行按拓扑顺序推进，遇到 hitl 节点先置 running，600ms 后置 waiting 并立即停止，
 *   不自动执行下游，提示「已进入人工确认」，与真实运行引擎的强制确认语义一致。
 *
 * DSL 契约：
 * - 导出 { name, version, nodes, edges } 的 YAML；导入同时兼容领域坐标（x/y）与
 *   Vue Flow 坐标（position），校验 type 合法性与连线端点存在后再替换画布。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import { Handle, MarkerType, Position, VueFlow, useVueFlow } from '@vue-flow/core'
import type { Connection, NodeMouseEvent } from '@vue-flow/core'
import { Background } from '@vue-flow/background'
import { Controls } from '@vue-flow/controls'
import { MiniMap } from '@vue-flow/minimap'
import yaml from 'js-yaml'
import type { Component } from 'vue'
import {
  IconBook, IconBranch, IconCode, IconDelete, IconDown, IconExport, IconFullscreen, IconHistory,
  IconImport, IconLeft, IconMinus, IconPlayArrow, IconPlus, IconRefresh, IconRight,
  IconRobot, IconSave, IconSend, IconSettings, IconSync, IconThunderbolt, IconUser
} from '@arco-design/web-vue/es/icon'
import { api, dispatchApi, type WorkflowVersionDiffView, type WorkflowVersionSnapshotView } from '@/api'
import { openExecutionStream, runtime, runtimeAvailable } from '@/api/runtime'
import type {
  ExecutionStatus, ExecutionView, FlowEdge, FlowNode, FlowNodeConfig, FlowNodeKind, HitlView,
  LifecycleStatus, NodeRunStatus, Workflow
} from '@/types'

/** 节点运行态（仅编辑器内使用） */
type NodeRuntimeStatus = 'idle' | 'running' | 'success' | 'waiting' | 'error'

/** Vue Flow 节点 data 结构 */
interface WFNodeData {
  label: string
  config: FlowNodeConfig
  status: NodeRuntimeStatus
}

/** 画布节点：只保留编辑器关心的字段（结构上兼容 Vue Flow Node），data 必填 */
interface WFNode {
  id: string
  type: FlowNodeKind
  position: { x: number; y: number }
  data: WFNodeData
}

/** 画布连线：只保留编辑器关心的字段（结构上兼容 Vue Flow Edge） */
interface WFEdge {
  id: string
  source: string
  target: string
  label?: string
  type?: string
  markerEnd?: string
  style?: { stroke?: string }
}

interface LogItem {
  time: string
  level: 'info' | 'running' | 'success' | 'waiting' | 'error'
  text: string
}

interface NodeMeta {
  kind: FlowNodeKind
  label: string
  desc: string
  color: string
  bg: string
  icon: Component
  defaultLabel: string
  defaultConfig: FlowNodeConfig
}

const NODE_KINDS: FlowNodeKind[] = ['trigger', 'agent', 'model', 'tool', 'knowledge', 'control', 'hitl', 'output']

/** 节点类型统一视觉口径（二期新增知识检索节点） */
const NODE_META: Record<FlowNodeKind, NodeMeta> = {
  trigger: { kind: 'trigger', label: '触发器', desc: '手动 / 定时 / Webhook / 事件', color: '#86909C', bg: '#f2f3f5', icon: IconThunderbolt, defaultLabel: '触发节点', defaultConfig: { triggerType: '手动', schedule: '' } },
  agent: { kind: 'agent', label: '智能体', desc: '调用已发布的智能体能力', color: '#165DFF', bg: '#e8f3ff', icon: IconRobot, defaultLabel: '智能体节点', defaultConfig: { agentName: '会议通知提醒与回执催办' } },
  model: { kind: 'model', label: '大模型', desc: '文本生成 / 推理 / 结构化抽取', color: '#722ED1', bg: '#f5e8ff', icon: IconCode, defaultLabel: '大模型节点', defaultConfig: { model: 'DeepSeek-V3' } },
  tool: { kind: 'tool', label: '工具', desc: 'MCP 服务 / 内部 API 调用', color: '#FF7D00', bg: '#fff7e8', icon: IconSettings, defaultLabel: '工具节点', defaultConfig: { service: 'meeting.getReceiptStatus' } },
  knowledge: { kind: 'knowledge', label: '知识检索', desc: '检索知识库并拼接引用上下文', color: '#7CB305', bg: '#f0fbe6', icon: IconBook, defaultLabel: '知识检索', defaultConfig: { knowledgeBaseIds: '', query: '', topK: 3 } },
  control: { kind: 'control', label: '控制', desc: '条件分支 / 循环 / 变量映射', color: '#00B42A', bg: '#e8ffea', icon: IconBranch, defaultLabel: '条件分支', defaultConfig: { expression: '未回执人数 > 0' } },
  hitl: { kind: 'hitl', label: '人工确认', desc: '高风险动作强制人工确认停点', color: '#F53F3F', bg: '#ffece8', icon: IconUser, defaultLabel: '人工确认', defaultConfig: { confirmRole: '会议发起人', timeout: 15, escalateTo: '团队负责人' } },
  output: { kind: 'output', label: '输出', desc: '消息推送 / 结果回写', color: '#13C2C2', bg: '#e8fffb', icon: IconSend, defaultLabel: '结果输出', defaultConfig: { channel: '企业微信' } }
}

const palette = NODE_KINDS.map(kind => NODE_META[kind])

const STATUS_TEXT: Record<NodeRuntimeStatus, string> = {
  idle: '待运行', running: '运行中', success: '成功', waiting: '待确认', error: '失败'
}

const route = useRoute()
const router = useRouter()
const { zoomIn, zoomOut, fitView, project } = useVueFlow()

const wf = ref<Workflow | null>(null)
const loading = ref(true)
const saving = ref(false)
const running = ref(false)

/* ============ 真实执行（P2-A）运行态 ============ */
/** 当前后端执行记录；为空表示本地模拟模式 */
const execution = ref<ExecutionView | null>(null)
/** 后端是否可用：首次试运行时探测一次，结果缓存 */
const backendReady = ref<boolean | null>(null)
/** HITL 确认弹窗 */
const hitlVisible = ref(false)
const currentHitl = ref<HitlView | null>(null)
const hitlOpinion = ref('')
const hitlSubmitting = ref(false)
/** SSE 关闭函数与轮询定时器 */
let closeStream: (() => void) | null = null
let pollTimer: number | null = null
/** 节点状态去重：只有状态变化时才写日志，避免轮询刷屏 */
const loggedNodeStatus = new Map<string, NodeRunStatus>()

/** Vue Flow 使用 ref 数组承载节点与连线，保证画布响应式更新 */
const nodes = ref<WFNode[]>([])
const edges = ref<WFEdge[]>([])
const selectedId = ref<string | null>(null)

const logs = ref<LogItem[]>([])
const logVisible = ref(true)
const versionsVisible = ref(false)
const diffVisible = ref(false)
// 工作流版本对比结果：含节点/连线级差异（对应后端 WorkflowDetailDto.VersionDiff）
const diffResult = ref<WorkflowVersionDiffView | null>(null)
const rollingBack = ref(false)
const dslVisible = ref(false)
const dslText = ref('')
const importVisible = ref(false)
const importText = ref('')

/** 撤销 / 重做快照栈（最多 30 步），仅记录结构性变更；快照存取领域模型，避免序列化画布内部对象 */
interface GraphSnapshot {
  nodes: FlowNode[]
  edges: FlowEdge[]
}
const undoStack = ref<GraphSnapshot[]>([])
const redoStack = ref<GraphSnapshot[]>([])

const snapGrid: [number, number] = [10, 10]

const selectedNode = computed<WFNode | null>(() => {
  for (const node of nodes.value) {
    if (node.id === selectedId.value) return node
  }
  return null
})
const selectedKind = computed<FlowNodeKind | null>(() => {
  const type = selectedNode.value?.type
  return isFlowNodeKind(type) ? type : null
})
const selectedLabel = computed<string>({
  get: () => selectedNode.value?.data.label || '',
  set: (value) => {
    if (selectedNode.value) selectedNode.value.data.label = value
  }
})
/** 配置字段按节点类型区分，使用宽松索引类型便于双向绑定 */
const selectedConfig = computed<Record<string, any>>(
  () => (selectedNode.value?.data.config ?? {}) as Record<string, any>
)

/* ============ T-M7-04 定时触发器预览 ============ */
/** 定时触发器保存前的执行时间预览：与后端调度同一套 TriggerFactory，避免表达式写法不一致 */
const triggerPreview = ref<string[]>([])
const triggerPreviewing = ref(false)
async function previewTriggerCron() {
  const cron = String(selectedConfig.value.schedule || '').trim()
  if (!cron) { triggerPreview.value = []; return }
  triggerPreviewing.value = true
  try {
    const result = await dispatchApi.previewSchedule({
      scheduleType: 'CRON', cronExpression: cron, scheduleZone: 'Asia/Shanghai', count: 3
    })
    triggerPreview.value = result.fireTimes || []
  } catch {
    triggerPreview.value = []
  } finally { triggerPreviewing.value = false }
}

/* ============ 通用工具 ============ */

function isFlowNodeKind(value: unknown): value is FlowNodeKind {
  return typeof value === 'string' && (NODE_KINDS as string[]).includes(value)
}

function colorOf(kind: FlowNodeKind) {
  return NODE_META[kind].color
}

function kindLabel(kind: FlowNodeKind | null) {
  return kind ? NODE_META[kind].label : '节点'
}

function statusText(status: NodeRuntimeStatus | undefined) {
  return status ? STATUS_TEXT[status] : STATUS_TEXT.idle
}

function statusChipClass(status: NodeRuntimeStatus | undefined) {
  if (status === 'success') return 'success'
  if (status === 'waiting') return 'warning'
  if (status === 'error') return 'danger'
  if (status === 'running') return 'primary'
  return ''
}

function statusClass(status: LifecycleStatus) {
  if (status === '已上线') return 'success'
  if (status === '灰度中') return 'warning'
  if (status === '待审核') return 'primary'
  return ''
}

/** 仅草稿 / 已下线允许编辑保存；待审核、灰度中、已上线为只读 */
const canEdit = computed(() => !!wf.value && ['草稿', '已下线'].includes(wf.value.status))

function nowTime() {
  return new Date().toLocaleTimeString('zh-CN', { hour12: false })
}

function appendLog(level: LogItem['level'], text: string) {
  logs.value.push({ time: nowTime(), level, text })
}

function sleep(ms: number) {
  return new Promise<void>(resolve => setTimeout(resolve, ms))
}

/* ============ 领域模型 ↔ Vue Flow 模型 ============ */

function toFlowNode(node: FlowNode): WFNode {
  return {
    id: node.id,
    type: node.type,
    position: { x: node.x, y: node.y },
    data: {
      label: node.label,
      config: { ...node.config },
      status: 'idle'
    }
  }
}

function toFlowEdge(edge: FlowEdge): WFEdge {
  return {
    id: edge.id,
    source: edge.source,
    target: edge.target,
    label: edge.label || '',
    type: 'smoothstep',
    markerEnd: MarkerType.ArrowClosed,
    style: { stroke: '#c9cdd4' }
  }
}

function toDomainNode(node: WFNode): FlowNode {
  return {
    id: node.id,
    type: isFlowNodeKind(node.type) ? node.type : 'agent',
    label: String(node.data?.label ?? '未命名节点'),
    x: Math.round(node.position?.x ?? 0),
    y: Math.round(node.position?.y ?? 0),
    config: { ...(node.data?.config ?? {}) }
  }
}

function toDomainEdge(edge: WFEdge): FlowEdge {
  const result: FlowEdge = { id: edge.id, source: edge.source, target: edge.target }
  if (typeof edge.label === 'string' && edge.label) result.label = edge.label
  return result
}

/** 使用显式循环转换，避免 Vue Flow 复杂泛型在 map 推断时触发深层实例化 */
function toDomainNodes(list: WFNode[]): FlowNode[] {
  const result: FlowNode[] = []
  for (const node of list) result.push(toDomainNode(node))
  return result
}

function toDomainEdges(list: WFEdge[]): FlowEdge[] {
  const result: FlowEdge[] = []
  for (const edge of list) result.push(toDomainEdge(edge))
  return result
}

/** 组装领域 Workflow：将画布节点/连线反向映射，并同步 HITL 与触发方式摘要 */
function buildWorkflow(): Workflow | null {
  const current = wf.value
  if (!current) return null
  const domainNodes = toDomainNodes(nodes.value)
  const domainEdges = toDomainEdges(edges.value)
  const triggerNode = domainNodes.find(n => n.type === 'trigger')
  const triggerValue = triggerNode?.config.triggerType
  return {
    ...current,
    nodes: domainNodes,
    edges: domainEdges,
    hitl: domainNodes.some(n => n.type === 'hitl'),
    trigger: typeof triggerValue === 'string' && triggerValue ? triggerValue : current.trigger
  }
}

/* ============ 加载与基础操作 ============ */

async function loadWorkflow() {
  loading.value = true
  resetRuntime()
  try {
    const id = String(route.params.id ?? '')
    if (!id) {
      Message.error('缺少工作流 ID')
      router.replace('/create/workflows')
      return
    }
    const data = await api.getWorkflow(id)
    if (!data) {
      Message.error('未找到该工作流')
      router.replace('/create/workflows')
      return
    }
    wf.value = data
    nodes.value = data.nodes.map(toFlowNode)
    edges.value = data.edges.map(toFlowEdge)
    selectedId.value = null
    logs.value = []
    appendLog('info', `已加载「${data.name}」${data.version}`)
  } finally {
    loading.value = false
  }

  await nextTick()
  setTimeout(() => { void fitView({ padding: 0.2 }) }, 80)
}

function backToList() {
  router.push('/create/workflows')
}

function fitCanvas() {
  void fitView({ padding: 0.2 })
}

function onNodeClick(event: NodeMouseEvent) {
  selectedId.value = event.node.id
}

function onDragStart(event: DragEvent, kind: FlowNodeKind) {
  if (!event.dataTransfer) return
  event.dataTransfer.setData('application/vueflow', kind)
  event.dataTransfer.effectAllowed = 'move'
}

/** 拖拽落点转换为画布坐标后添加节点 */
function onDrop(event: DragEvent) {
  const kind = event.dataTransfer?.getData('application/vueflow')
  if (!isFlowNodeKind(kind)) return
  const position = project({ x: event.clientX, y: event.clientY })
  addNode(kind, { x: Math.round(position.x - 90), y: Math.round(position.y - 24) })
}

function addNode(kind: FlowNodeKind, position?: { x: number; y: number }) {
  snapshot()
  const meta = NODE_META[kind]
  const seq = nodes.value.filter(n => n.type === kind).length + 1
  const index = nodes.value.length
  const id = `${kind}-${Date.now().toString(36)}-${seq}`
  nodes.value = [
    ...nodes.value,
    {
      id,
      type: kind,
      position: position ?? { x: 120 + (index % 5) * 220, y: 120 + Math.floor(index / 5) * 120 },
      data: {
        label: `${meta.defaultLabel} ${seq}`,
        config: { ...meta.defaultConfig },
        status: 'idle'
      }
    }
  ]
  selectedId.value = id
}

/** 连线：生成唯一 id，删除节点时同步清理 */
function onConnect(connection: Connection) {
  snapshot()
  const id = `e-${connection.source}-${connection.target}-${Date.now().toString(36)}`
  edges.value = [
    ...edges.value,
    {
      id,
      source: connection.source,
      target: connection.target,
      label: '',
      type: 'smoothstep',
      markerEnd: MarkerType.ArrowClosed,
      style: { stroke: '#c9cdd4' }
    }
  ]
}

function deleteSelected() {
  const id = selectedId.value
  if (!id) return
  snapshot()
  nodes.value = nodes.value.filter(n => n.id !== id)
  edges.value = edges.value.filter(e => e.source !== id && e.target !== id)
  selectedId.value = null
}

/* ============ 撤销 / 重做 ============ */

function cloneGraph(): GraphSnapshot {
  return JSON.parse(JSON.stringify({
    nodes: toDomainNodes(nodes.value),
    edges: toDomainEdges(edges.value)
  })) as GraphSnapshot
}

function restoreGraph(graph: GraphSnapshot) {
  nodes.value = graph.nodes.map(toFlowNode)
  edges.value = graph.edges.map(toFlowEdge)
  selectedId.value = null
}

function snapshot() {
  undoStack.value.push(cloneGraph())
  if (undoStack.value.length > 30) undoStack.value.shift()
  redoStack.value = []
}

function undo() {
  const previous = undoStack.value.pop()
  if (!previous) return
  redoStack.value.push(cloneGraph())
  restoreGraph(previous)
}

function redo() {
  const next = redoStack.value.pop()
  if (!next) return
  undoStack.value.push(cloneGraph())
  restoreGraph(next)
}

function onKeydown(event: KeyboardEvent) {
  const target = event.target as HTMLElement | null
  const tag = target?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || target?.isContentEditable) return

  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'z') {
    event.preventDefault()
    if (event.shiftKey) redo()
    else undo()
    return
  }
  if ((event.key === 'Delete' || event.key === 'Backspace') && selectedId.value) {
    event.preventDefault()
    deleteSelected()
  }
}

/** 自动布局：按节点数组顺序横向排布 */
function autoLayout() {
  snapshot()
  nodes.value = nodes.value.map((node, index) => ({
    ...node,
    position: { x: 120 + index * 220, y: 160 }
  }))
  setTimeout(() => { void fitView({ padding: 0.2 }) }, 60)
  Message.success('已按节点顺序横向排布')
}

/* ============ 试运行（含 HITL 停点） ============ */

/** 拓扑排序：优先保证上游先执行；存在环时按节点数组顺序补齐 */
function topoOrder(): WFNode[] {
  const byId = new Map<string, WFNode>(nodes.value.map(node => [node.id, node] as const))
  const outgoing = new Map<string, string[]>()
  const indegree = new Map<string, number>()

  for (const node of nodes.value) {
    outgoing.set(node.id, [])
    indegree.set(node.id, 0)
  }
  for (const edge of edges.value) {
    if (!byId.has(edge.source) || !byId.has(edge.target)) continue
    outgoing.get(edge.source)?.push(edge.target)
    indegree.set(edge.target, (indegree.get(edge.target) ?? 0) + 1)
  }

  const queue = nodes.value.filter(node => (indegree.get(node.id) ?? 0) === 0).map(node => node.id)
  const ordered: WFNode[] = []

  while (queue.length) {
    const id = queue.shift()
    if (!id) continue
    const node = byId.get(id)
    if (node) ordered.push(node)
    for (const next of outgoing.get(id) ?? []) {
      const remaining = (indegree.get(next) ?? 0) - 1
      indegree.set(next, remaining)
      if (remaining === 0) queue.push(next)
    }
  }

  if (ordered.length < nodes.value.length) {
    for (const node of nodes.value) {
      if (!ordered.includes(node)) ordered.push(node)
    }
  }
  return ordered
}

/**
 * 试运行入口。
 *
 * 优先接入 P2-A 真实运行引擎（后端可用时走 SSE + 轮询）；
 * 后端不可用时自动回退到一期本地模拟，保证演示不中断。
 */
async function runTrial() {
  if (running.value) return
  if (!nodes.value.length) {
    Message.warning('画布为空，请先添加节点')
    return
  }

  resetRuntime()
  logVisible.value = true
  logs.value = []
  for (const node of nodes.value) node.data.status = 'idle'
  loggedNodeStatus.clear()
  appendLog('info', `开始试运行「${wf.value?.name ?? ''}」`)
  running.value = true

  // 每次试运行都重新探测：页面加载时的探测失败不应让后续运行一直退回本地模拟
  backendReady.value = await runtimeAvailable(true)
  if (backendReady.value) {
    try {
      await runOnBackend()
      return
    } catch (error) {
      appendLog('error', `运行引擎启动失败：${(error as Error).message}，已回退本地模拟`)
      Message.warning(`后端运行引擎启动失败：${(error as Error).message}，本次使用本地模拟`)
    }
  } else {
    appendLog('warn', '未探测到后端运行引擎，本次使用本地模拟')
  }
  await runSimulated()
}

/** 本地模拟：一期保留的演示路径，按拓扑顺序推进并遵守 HITL 停点 */
async function runSimulated() {
  appendLog('info', '按拓扑顺序执行（本地模拟）')

  for (const item of topoOrder()) {
    const node = nodes.value.find(n => n.id === item.id)
    if (!node) continue
    node.data.status = 'running'
    appendLog('running', `执行节点「${node.data.label}」（${kindLabel(isFlowNodeKind(node.type) ? node.type : null)}）`)
    await sleep(600)

    // HITL 停点：人工确认节点置 waiting 并停止推进，等待真实审批后再继续下游
    if (node.type === 'hitl') {
      node.data.status = 'waiting'
      appendLog('waiting', `「${node.data.label}」已进入人工确认，流程暂停，等待确认后继续`)
      Message.warning('已进入人工确认，试运行已暂停')
      running.value = false
      return
    }

    node.data.status = 'success'
    appendLog('success', `节点「${node.data.label}」执行成功`)
  }

  appendLog('success', '试运行完成，全部节点执行成功')
  Message.success('试运行完成')
  running.value = false
}

/* ============ P2-A 真实执行：提交 / 订阅 / 人工确认 / 取消 ============ */

/** 清理上一次执行的连接与状态 */
function resetRuntime() {
  closeStream?.()
  closeStream = null
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
  execution.value = null
  hitlVisible.value = false
  currentHitl.value = null
  hitlOpinion.value = ''
}

/** 把当前画布提交给后端运行引擎（无需先保存） */
async function runOnBackend() {
  const payload = buildWorkflow()
  if (!payload) {
    appendLog('error', '流程尚未加载完成，无法提交运行引擎')
    running.value = false
    return
  }
  const created = await runtime.runInline(payload.name, payload.nodes, payload.edges, {})
  execution.value = created
  appendLog('info', `已提交运行引擎，执行 ID ${created.id}`)
  applyExecution(created)
  watchExecution(created.id)
}

/** 订阅执行事件：SSE 实时推送为主，轮询兜底防止代理层拦截长连接 */
function watchExecution(id: string) {
  closeStream = openExecutionStream(id, {
    onSnapshot: ex => applyExecution(ex),
    onHitl: hitl => {
      currentHitl.value = hitl
      hitlVisible.value = true
    },
    onDone: ex => {
      applyExecution(ex)
      running.value = false
    },
    onError: () => {
      // 交由轮询兜底，不打断用户操作
    }
  })

  if (pollTimer !== null) window.clearInterval(pollTimer)
  pollTimer = window.setInterval(async () => {
    try {
      const latest = await runtime.getExecution(id)
      applyExecution(latest)
      if (['SUCCESS', 'FAILED', 'CANCELLED'].includes(latest.status) && pollTimer !== null) {
        window.clearInterval(pollTimer)
        pollTimer = null
      }
    } catch {
      // 单次轮询失败忽略，下一轮重试
    }
  }, 1200)
}

/** 把后端执行快照映射回画布节点状态与日志 */
function applyExecution(ex: ExecutionView) {
  execution.value = ex
  for (const item of ex.nodes) {
    const node = nodes.value.find(n => n.id === item.nodeId)
    if (!node) continue
    node.data.status = mapNodeStatus(item.status)
    const prev = loggedNodeStatus.get(item.nodeId)
    if (prev !== item.status) {
      loggedNodeStatus.set(item.nodeId, item.status)
      if (item.status === 'RUNNING') appendLog('running', `执行节点「${item.label}」`)
      else if (item.status === 'SUCCESS') appendLog('success', `节点「${item.label}」执行成功`)
      else if (item.status === 'WAITING') appendLog('waiting', `「${item.label}」等待人工确认，流程已暂停`)
      else if (item.status === 'FAILED') appendLog('error', `节点「${item.label}」执行失败：${item.errorMessage || ''}`)
      else if (item.status === 'SKIPPED') appendLog('info', `节点「${item.label}」已跳过`)
    }
  }

  if (ex.hitl && ex.status === 'WAITING_HITL') {
    currentHitl.value = ex.hitl
    hitlVisible.value = true
  }
  if (ex.status === 'SUCCESS') {
    if (running.value) {
      appendLog('success', `执行完成，共 ${ex.totalNodes} 个节点，耗时 ${ex.durationMs}ms`)
      Message.success('执行完成')
    }
    running.value = false
  } else if (ex.status === 'FAILED') {
    if (running.value) appendLog('error', `执行失败：${ex.errorMessage || '未知错误'}`)
    running.value = false
  } else if (ex.status === 'CANCELLED') {
    appendLog('waiting', '执行已取消')
    running.value = false
  } else {
    running.value = true
  }
}

/** 后端节点状态 → 画布节点状态 */
function mapNodeStatus(status: NodeRunStatus): NodeRuntimeStatus {
  const map: Record<NodeRunStatus, NodeRuntimeStatus> = {
    PENDING: 'idle',
    RUNNING: 'running',
    SUCCESS: 'success',
    WAITING: 'waiting',
    FAILED: 'error',
    SKIPPED: 'idle'
  }
  return map[status]
}

/** 执行状态对应的标签样式 */
function execChipClass(status: ExecutionStatus) {
  if (status === 'SUCCESS') return 'success'
  if (status === 'WAITING_HITL') return 'warning'
  if (status === 'FAILED') return 'danger'
  if (status === 'RUNNING') return 'primary'
  return ''
}

/** 提交人工确认：通过则继续下游，驳回则终止流程 */
async function submitHitl(approved: boolean) {
  if (!execution.value) return
  hitlSubmitting.value = true
  try {
    const latest = await runtime.resumeExecution(execution.value.id, approved, hitlOpinion.value.trim())
    applyExecution(latest)
    hitlVisible.value = false
    hitlOpinion.value = ''
    appendLog(approved ? 'success' : 'error',
      approved ? '人工确认通过，继续执行下游节点' : '人工确认驳回，流程终止')
  } catch (error) {
    Message.error((error as Error).message || '人工确认提交失败')
  } finally {
    hitlSubmitting.value = false
  }
}

/** 取消执行 */
async function cancelRun() {
  if (!execution.value) return
  try {
    const latest = await runtime.cancelExecution(execution.value.id)
    applyExecution(latest)
    Message.info('已取消执行')
  } catch (error) {
    Message.error((error as Error).message || '取消失败')
  }
}

/* ============ 保存 / 版本 / 发布 ============ */

async function persistGraph(silent: boolean): Promise<Workflow | null> {
  const payload = buildWorkflow()
  if (!payload) return null
  // 保存前强制 DSL 校验：前端先拦截，避免把非法画布提交到后端再回滚
  try {
    const validation = await api.validateWorkflow(payload)
    if (!validation.valid) {
      Message.error(`画布校验未通过：${validation.errors.join('；')}`)
      return null
    }
  } catch (error) {
    Message.error((error as Error).message || 'DSL 校验失败')
    return null
  }
  saving.value = true
  try {
    const saved = await api.saveWorkflow(payload)
    wf.value = { ...saved }
    if (!silent) Message.success('工作流已保存')
    return saved
  } finally {
    saving.value = false
  }
}

async function save() {
  await persistGraph(false)
}

async function saveNewVersion() {
  const saved = await persistGraph(true)
  if (!saved) return
  saving.value = true
  try {
    const updated = await api.saveWorkflowVersion(saved.id, `编辑器保存 · ${new Date().toLocaleString('zh-CN')}`)
    if (!updated) {
      Message.error('保存新版本失败')
      return
    }
    wf.value = { ...updated }
    Message.success(`已保存新版本 ${updated.version}`)
  } finally {
    saving.value = false
  }
}

/** 上一版本号：版本链按时间倒序，i+1 即上一版 */
function previousVersion(index: number): string {
  const list = wf.value?.versions || []
  return index + 1 < list.length ? (list[index + 1]?.version || '') : ''
}

const diffGroups = computed(() => {
  const diff = diffResult.value
  if (!diff) return []
  return [
    { label: '新增节点', items: diff.addedNodes },
    { label: '删除节点', items: diff.removedNodes },
    { label: '变更节点', items: diff.changedNodes },
    { label: '新增连线', items: diff.addedEdges },
    { label: '删除连线', items: diff.removedEdges }
  ]
})

async function compareVersion(left: string, right: string) {
  if (!wf.value) return
  try {
    diffResult.value = await api.compareWorkflowVersions(wf.value.id, left, right)
    diffVisible.value = true
  } catch (error) {
    Message.error((error as Error).message || '版本对比失败')
  }
}

/* 版本快照：拉取指定版本的完整节点与连线留痕 */
const snapshotVisible = ref(false)
// 版本快照数据（命名为 versionSnapshot，避免与历史快照函数 snapshot() 重名）
const versionSnapshot = ref<WorkflowVersionSnapshotView | null>(null)

async function viewVersionSnapshot(version: string) {
  if (!wf.value) return
  try {
    versionSnapshot.value = await api.workflowVersionDetail(wf.value.id, version)
    snapshotVisible.value = true
  } catch (error) {
    Message.error((error as Error).message || '版本快照加载失败')
  }
}

/** 回滚：后端生成新版本，前端重新加载画布与版本链 */
function rollbackVersion(version: string) {
  if (!wf.value) return
  Modal.confirm({
    title: '回滚版本',
    content: `确认把画布回滚到 ${version}？系统会生成一个新版本，历史版本保持可追溯。`,
    okText: '回滚',
    cancelText: '取消',
    onOk: async () => {
      rollingBack.value = true
      try {
        await api.rollbackWorkflowVersion(wf.value!.id, version)
        await loadWorkflow()
        Message.success(`已回滚到 ${version}，并生成新版本`)
      } catch (error) {
        Message.error((error as Error).message || '回滚失败')
      } finally {
        rollingBack.value = false
      }
    }
  })
}

/** 提交审核：先落库，再进入待审核并生成统一审批单 */
async function submitReview() {
  if (!wf.value) return
  const saved = await persistGraph(true)
  if (!saved) return
  try {
    const updated = await api.submitWorkflow(saved.id)
    wf.value = { ...wf.value, ...updated, nodes: saved.nodes, edges: saved.edges }
    Message.success('已提交审核，等待平台管理员审批')
  } catch (error) {
    Message.error((error as Error).message || '提交失败')
  }
}

/** 全量发布：仅审批通过进入灰度后可操作 */
async function publishWorkflow() {
  if (!wf.value) return
  try {
    const published = await api.publishWorkflow(wf.value.id)
    wf.value = { ...wf.value, ...published }
    Message.success('已全量发布上线')
  } catch (error) {
    Message.error((error as Error).message || '发布失败')
  }
}

/** 下线：灰度中 / 已上线可操作，下线后恢复可编辑 */
async function offlineWorkflow() {
  if (!wf.value) return
  try {
    const updated = await api.offlineWorkflow(wf.value.id)
    wf.value = { ...wf.value, ...updated }
    Message.success('已下线，可继续编辑后重新提交审核')
  } catch (error) {
    Message.error((error as Error).message || '下线失败')
  }
}

/* ============ DSL 导出 / 导入 ============ */

function openExport() {
  const payload = buildWorkflow()
  if (!payload) return
  dslText.value = yaml.dump(
    { name: payload.name, version: payload.version, nodes: payload.nodes, edges: payload.edges },
    { noRefs: true, lineWidth: 120 }
  )
  dslVisible.value = true
}

async function copyDsl() {
  try {
    await navigator.clipboard.writeText(dslText.value)
    Message.success('DSL 已复制到剪贴板')
  } catch {
    Message.error('复制失败，请手动选中文本复制')
  }
}

function openImport() {
  importText.value = ''
  importVisible.value = true
}

function normalizeImportNode(raw: unknown, index: number): WFNode {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    throw new Error(`第 ${index + 1} 个节点格式不正确`)
  }
  const item = raw as Record<string, unknown>
  if (!isFlowNodeKind(item.type)) {
    throw new Error(`第 ${index + 1} 个节点 type 不合法`)
  }
  const data = item.data && typeof item.data === 'object' && !Array.isArray(item.data)
    ? (item.data as Record<string, unknown>)
    : {}
  const rawConfig = item.config ?? data.config
  const config: FlowNodeConfig = rawConfig && typeof rawConfig === 'object' && !Array.isArray(rawConfig)
    ? { ...(rawConfig as FlowNodeConfig) }
    : {}
  const rawPosition = item.position && typeof item.position === 'object' && !Array.isArray(item.position)
    ? (item.position as Record<string, unknown>)
    : { x: item.x, y: item.y }

  return {
    id: String(item.id ?? `node-${index + 1}`),
    type: item.type,
    position: {
      x: Number(rawPosition.x) || 0,
      y: Number(rawPosition.y) || 0
    },
    data: {
      label: String(item.label ?? data.label ?? '未命名节点'),
      config,
      status: 'idle'
    }
  }
}

function normalizeImportEdge(raw: unknown, index: number): WFEdge {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    throw new Error(`第 ${index + 1} 条连线格式不正确`)
  }
  const item = raw as Record<string, unknown>
  const source = String(item.source ?? '')
  const target = String(item.target ?? '')
  if (!source || !target) {
    throw new Error(`第 ${index + 1} 条连线缺少 source / target`)
  }
  return {
    id: String(item.id ?? `e-${source}-${target}-${index}`),
    source,
    target,
    label: item.label ? String(item.label) : '',
    type: 'smoothstep',
    markerEnd: MarkerType.ArrowClosed,
    style: { stroke: '#c9cdd4' }
  }
}

function applyImport() {
  try {
    const parsed = yaml.load(importText.value)
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new Error('根节点必须是对象')
    }
    const raw = parsed as Record<string, unknown>
    if (!Array.isArray(raw.nodes) || !Array.isArray(raw.edges)) {
      throw new Error('缺少 nodes / edges 数组')
    }

    const nextNodes = raw.nodes.map((item, index) => normalizeImportNode(item, index))
    const idSet = new Set(nextNodes.map(node => node.id))
    if (idSet.size !== nextNodes.length) throw new Error('节点 id 存在重复')

    const nextEdges = raw.edges.map((item, index) => normalizeImportEdge(item, index))
    for (const edge of nextEdges) {
      if (!idSet.has(edge.source) || !idSet.has(edge.target)) {
        throw new Error(`连线「${edge.id}」引用了不存在的节点`)
      }
    }

    snapshot()
    nodes.value = nextNodes
    edges.value = nextEdges
    selectedId.value = null
    importVisible.value = false
    importText.value = ''
    setTimeout(() => { void fitView({ padding: 0.2 }) }, 60)
    Message.success(`DSL 导入成功：${nextNodes.length} 个节点 / ${nextEdges.length} 条连线`)
  } catch (error) {
    Message.error(`DSL 解析失败：${(error as Error).message}`)
  }
}

onMounted(async () => {
  window.addEventListener('keydown', onKeydown)
  await loadWorkflow()
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  // 离开页面必须关闭 SSE 与轮询，避免后台持续请求
  resetRuntime()
})
</script>

<style scoped>
.loading-wrap {
  height: 320px; display: flex; align-items: center; justify-content: center; gap: 10px;
}
.editor {
  height: calc(100vh - 106px); min-height: 660px;
  display: flex; flex-direction: column; gap: 10px;
}
.ed-top {
  display: flex; align-items: center; justify-content: space-between;
  gap: 10px; flex-wrap: wrap; padding: 9px 12px;
}
.wf-name { font-size: 14.5px; }
.tools { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.trigger-preview { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-top: 6px; }

.ed-main { flex: 1; min-height: 0; display: flex; gap: 10px; }
.ed-notice {
  padding: 8px 14px; border-radius: 6px;
  background: var(--brand-bg); color: var(--brand); font-size: 12.5px;
}

/* 左侧节点库 */
.lib { width: 204px; flex: 0 0 204px; display: flex; flex-direction: column; overflow: hidden; }
.lib-body { flex: 1; overflow-y: auto; padding: 8px; }
.lib-item {
  display: flex; align-items: center; gap: 8px;
  padding: 8px; border-radius: 8px; border: 1px dashed transparent;
  cursor: grab; user-select: none;
}
.lib-item:hover { background: var(--fill-1); border-color: var(--line); }
.lib-item b { font-size: 12.5px; }
.lib-ic {
  width: 28px; height: 28px; flex: 0 0 28px; border-radius: 7px;
  display: flex; align-items: center; justify-content: center; font-size: 14px;
}
.lib-tip {
  padding: 9px 12px; border-top: 1px solid var(--line-2);
  font-size: 11px; line-height: 1.6; color: var(--ink-3); background: var(--fill-1);
}

/* 中间画布 */
.canvas-col { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 8px; }
.canvas-wrap {
  flex: 1; min-height: 300px; position: relative; overflow: hidden;
  background: var(--panel-bg); border: 1px solid var(--line); border-radius: 10px;
}
.flow { width: 100%; height: 100%; }
.node-card { width: 190px; }
.node-card .nt { min-width: 0; }
.nt-label { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.st-dot {
  width: 7px; height: 7px; border-radius: 50%; flex: 0 0 7px;
  background: var(--ink-3); display: inline-block;
}
.st-dot.running { background: #165dff; box-shadow: 0 0 0 3px rgba(22, 93, 255, 0.15); animation: pulse 1s ease-in-out infinite; }
.st-dot.success { background: #00b42a; }
.st-dot.waiting { background: #ff7d00; }
.st-dot.error { background: #f53f3f; }
@keyframes pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.35; }
}

/* 底部执行日志 */
.log-panel { flex: 0 0 auto; overflow: hidden; }
.log-h {
  display: flex; align-items: center; gap: 8px;
  padding: 8px 12px; cursor: pointer; user-select: none; font-size: 12.5px;
}
.log-body {
  max-height: 132px; overflow-y: auto;
  padding: 8px 12px; border-top: 1px solid var(--line-2);
  font-size: 11.5px;
}
.log-line { display: flex; gap: 8px; line-height: 1.9; }
.log-time { flex: 0 0 62px; color: var(--ink-3); font-family: 'JetBrains Mono', Consolas, monospace; }
.log-line.success .log-text { color: var(--success); }
.log-line.running .log-text { color: var(--brand); }
.log-line.waiting .log-text { color: var(--warning); }
.log-line.error .log-text { color: var(--danger); }

/* 右侧属性面板 */
.prop { width: 288px; flex: 0 0 288px; overflow-y: auto; }
.prop-body { padding: 12px 14px; }
.prop-body :deep(.arco-form-item) { margin-bottom: 14px; }

/* 版本抽屉 */
.version-tip { line-height: 1.6; padding-bottom: 10px; border-bottom: 1px solid var(--line-2); }
.ver-item { padding: 12px 0; border-bottom: 1px dashed var(--line-2); }

/* 人工确认弹窗内容 */
.hitl-title { font-size: 15px; font-weight: 600; }
.hitl-payload {
  background: var(--fill-1); border: 1px solid var(--line-2); border-radius: 8px;
  padding: 8px 10px; margin: 10px 0 12px; max-height: 150px; overflow: auto;
  white-space: pre-wrap; word-break: break-all;
}
.danger-text { color: var(--danger); }

@media (max-width: 1200px) {
  .lib { width: 176px; flex-basis: 176px; }
  .prop { width: 250px; flex-basis: 250px; }
  .editor { height: auto; min-height: 720px; }
  .canvas-wrap { height: 520px; flex: 0 0 520px; }
}
</style>
