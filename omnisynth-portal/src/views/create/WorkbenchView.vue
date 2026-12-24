<template>
  <div class="workbench-page">
    <!-- 加载态与异常态：避免直接渲染空对象导致模板报错 -->
    <div v-if="loading" class="panel empty-box"><a-spin /> 正在加载工作台配置…</div>
    <div v-else-if="!agent" class="panel empty-box">
      <icon-info-circle :size="24" />
      <div class="mt8">未找到该智能体，可能已被删除或当前角色无权限。</div>
      <a-link class="mt8" @click="router.push('/create')">返回创建中心</a-link>
    </div>

    <template v-else-if="agent">
      <!-- 头部：名称、版本、状态与发布动作 -->
      <div class="page-head">
        <div>
          <h1>{{ agent.name }}</h1>
        </div>
        <div class="acts">
          <span class="chip" :class="statusClass(agent.status)"><span class="dot"></span>{{ agent.status }}</span>
          <a-select
            v-model="version"
            size="small"
            style="width: 116px"
            :loading="versionsLoading"
            :trigger-props="{ autoFitPopupMinWidth: true }"
            @change="onVersionChange"
          >
            <a-option v-for="item in versionOptions" :key="item.version" :value="item.version">
              {{ item.version }}{{ item.version === agent.version ? '（当前）' : '' }}
            </a-option>
          </a-select>
          <a-button v-if="canEdit" @click="saveDraft"><template #icon><icon-save /></template>保存草稿</a-button>
          <a-button v-if="canEdit" @click="submitReview"><template #icon><icon-send /></template>提交审核</a-button>
          <a-button v-if="agent.status === '灰度中'" type="primary" @click="publishAgent">
            <template #icon><icon-thunderbolt /></template>全量发布
          </a-button>
          <a-button
            v-if="agent.status === '灰度中' || agent.status === '已上线'"
            status="warning"
            @click="offlineAgent"
          >下线</a-button>
        </div>
      </div>

      <!-- 审批状态提示：待审核期间配置锁定，审批通过后由管理员放量 -->
      <div v-if="agent.status === '待审核'" class="notice info">
        <icon-info-circle />
        已提交审核，等待平台管理员在「我的工作 → 我的审批」处理；审核通过后进入灰度，驳回则退回草稿。
      </div>

      <!-- 灰度状态提示：明确全量发布的条件与操作入口 -->
      <div v-if="agent.status === '灰度中'" class="notice info">
        <icon-info-circle />
        <div>
          <b>灰度中 → 已上线</b>：需先由审批中心审核通过进入灰度；灰度试运行期间请确认调用成功率、人工确认事项无阻断问题。
          操作入口：本页右上角「全量发布」，或「开发者中心 → 智能体接入 → 全量上线」。发布后门户与控制台上线数量同步更新；如需回退可点击「下线」。
        </div>
      </div>

      <!-- 高风险提示：含高风险动作的智能体在运行链路中强制插入 HITL -->
      <div v-if="agent.hitl" class="notice warn">
        <icon-safe />
        该智能体登记了高风险动作（用印 / 派单 / 发布 / 资金 / 合规初筛），平台强制启用人工确认节点，未确认的动作不得执行。
      </div>

      <!-- 三栏工作台：左配置项 → 中表单 → 右在线调试 -->
      <div class="workbench-grid">
        <!-- 左：配置项导航 -->
        <div class="panel side">
          <div class="panel-h"><b>配置项</b></div>
          <div class="panel-b tight">
            <div
              v-for="s in SECTIONS"
              :key="s.key"
              class="nav-row"
              :class="{ active: activeSection === s.key }"
              @click="activeSection = s.key"
            >
              <div class="nav-ic"><component :is="s.icon" /></div>
              <div class="flex1">
                <div class="nav-t">
                  {{ s.label }}
                  <span v-if="s.required" class="req">必选</span>
                </div>
                <div class="nav-s">{{ sectionState(s.key) }}</div>
              </div>
            </div>
          </div>
        </div>

        <!-- 中：当前配置项表单 -->
        <div class="panel main">
          <div class="panel-h">
            <div class="row gap8">
              <b>{{ sectionTitle }}</b>
              <span v-if="activeRequired" class="chip danger">必选</span>
            </div>
            <span class="small muted">配置保存在草稿版本，发布后生效</span>
          </div>
          <div class="panel-b">
            <!-- 查看历史版本：只读展示该版本保存时的配置，恢复需显式点「回滚到该版本」 -->
            <div v-if="viewingHistory" class="version-view">
              <div class="notice info">
                <icon-history />
                <div>
                  正在查看历史版本 <b>{{ version }}</b>，保存于 {{ historySnapshot?.savedAt }}
                  （{{ historySnapshot?.operator }} · {{ historySnapshot?.note }}）。此处为只读内容，不会影响当前配置。
                </div>
              </div>
              <div class="acts-row">
                <a-button size="small" @click="exitHistoryView">返回当前版本</a-button>
                <a-button size="small" type="primary" :disabled="!canEdit" @click="rollbackToViewed">
                  <template #icon><icon-undo /></template>回滚到该版本
                </a-button>
              </div>
              <div class="field">
                <div class="field-h"><b>系统提示词</b><span class="small muted">该版本保存时的内容</span></div>
                <a-textarea :model-value="String(historySnapshot?.config?.prompt || '')" :rows="14" readonly />
              </div>
              <div class="row gap8 wrap">
                <span class="chip">模型 {{ historySnapshot?.config?.modelId || '未配置' }}</span>
                <span class="chip">知识库 {{ (historySnapshot?.config?.knowledgeIds as string[])?.length || 0 }} 个</span>
                <span class="chip">工具 {{ (historySnapshot?.config?.tools as string[])?.length || 0 }} 个</span>
              </div>
            </div>

            <template v-else>
            <!-- Prompt 编排 -->
            <template v-if="activeSection === 'prompt'">
              <div class="field">
                <div class="field-h">
                  <b>系统提示词</b>
                  <span class="small muted">它就是智能体的工作说明书，写清角色、要做的事和不能做的事</span>
                </div>
                <a-textarea v-model="systemPrompt" :rows="14" placeholder="描述角色、任务、约束与输出格式" />
                <div class="acts-row">
                  <a-button size="small" :disabled="!canEdit" @click="saveVersion">
                    <template #icon><icon-save /></template>保存配置
                  </a-button>
                  <a-button size="small" :disabled="versionOptions.length < 2" @click="compareVersion">
                    <template #icon><icon-swap /></template>版本对比
                  </a-button>
                </div>
              </div>
            </template>

            <!-- 模型选择 -->
            <template v-else-if="activeSection === 'model'">
              <div class="notice info">
                <icon-info-circle />
                模型调用统一经 LiteLLM 路由：按租户配额、合规等级与灰度策略自动选择供应商，禁止机密数据流向境外模型。
              </div>
              <div class="model-grid">
                <div
                  v-for="m in models"
                  :key="m.id"
                  class="model-card"
                  :class="{ active: selectedModelId === m.id, disabled: m.status !== '启用' }"
                  @click="selectModel(m)"
                >
                  <div class="row between">
                    <a-radio v-model="selectedModelId" :value="m.id" :disabled="m.status !== '启用'" />
                    <span class="chip" :class="m.status === '启用' ? 'success' : ''">{{ m.status }}</span>
                  </div>
                  <b class="model-name">{{ m.name }}</b>
                  <div class="small muted">{{ m.provider }} · 上下文 {{ m.contextWindow }}</div>
                  <div class="model-tags">
                    <span class="chip">{{ m.compliance }}</span>
                    <span v-if="m.privateDeploy" class="chip cyan">私有化</span>
                  </div>
                  <div class="small muted mono">¥{{ m.priceIn }} / ¥{{ m.priceOut }} 每千 Token</div>
                </div>
              </div>

              <div class="field mt16">
                <div class="field-h">
                  <b>生成参数</b>
                  <span class="small muted">调好后点「保存草稿」存下来，试运行即按当前参数调用模型</span>
                </div>
                <!-- 长度上限是最常改的一项，留在高级选项外直接可见 -->
                <div class="param-row">
                  <span>最大 Token</span>
                  <a-input-number v-model="params.maxTokens" :min="256" :step="256" class="flex1" />
                </div>
                <!-- 其余三项属于调优项，收起避免干扰；展开状态不参与保存 -->
                <div class="adv-toggle" @click="advancedOpen = !advancedOpen">
                  <icon-down :class="{ rotated: advancedOpen }" />
                  <span>高级选项</span>
                  <span class="small muted">Temperature · Top P · 频率惩罚</span>
                </div>
                <div v-if="advancedOpen" class="adv-body">
                  <div class="param-row">
                    <span>Temperature</span>
                    <a-slider v-model="params.temperature" :min="0" :max="2" :step="0.1" class="flex1" />
                    <span class="mono param-val">{{ params.temperature.toFixed(1) }}</span>
                  </div>
                  <div class="param-row">
                    <span>Top P</span>
                    <a-slider v-model="params.topP" :min="0" :max="1" :step="0.05" class="flex1" />
                    <span class="mono param-val">{{ params.topP.toFixed(2) }}</span>
                  </div>
                  <div class="param-row">
                    <span>频率惩罚</span>
                    <a-input-number v-model="params.frequencyPenalty" :min="-2" :max="2" :step="0.1" class="flex1" />
                  </div>
                </div>
              </div>
            </template>

            <!-- 工具挂载 -->
            <template v-else-if="activeSection === 'tools'">
              <div class="row between mb12">
                <span class="small muted">
                  已挂载 {{ selectedToolRefs.length }} 个工具（来自 {{ mountedToolGroups.length }} 个 MCP 服务），工具调用全部经 MCP 网关注册与鉴权
                </span>
                <a-button size="small" @click="openToolCatalog">
                  <template #icon><icon-plus /></template>从 MCP 服务目录选择工具
                </a-button>
              </div>

              <!-- 已挂载工具回显：按服务分组列出具体工具名，让用户清楚挂了哪些 -->
              <div v-if="mountedToolGroups.length" class="mounted-tools mb12">
                <div v-for="group in mountedToolGroups" :key="group.service.id" class="mounted-group">
                  <div class="row gap8">
                    <b>{{ group.service.name }}</b>
                    <span class="chip">{{ group.tools.length }} 个工具</span>
                  </div>
                  <div class="tool-chips">
                    <span v-for="name in group.tools" :key="name" class="chip primary mono">{{ name }}</span>
                  </div>
                </div>
              </div>
              <div v-else class="notice mb12">
                <icon-info-circle />
                还没有挂载任何工具。点右上角「从 MCP 服务目录选择工具」，按需勾选后保存草稿即可。
              </div>

              <div class="mcp-list">
                <div v-for="m in mcpMounts" :key="m.service.id" class="mcp-card" :class="{ mounted: m.mounted }">
                  <div class="flex1">
                    <div class="row gap8">
                      <b>{{ m.service.name }}</b>
                      <span class="chip" :class="m.service.status === '已上架' ? 'success' : 'warning'">{{ m.service.status }}</span>
                    </div>
                    <div class="small muted mt8">
                      {{ m.service.system }} · {{ m.service.transport }} · {{ m.service.auth }} · {{ m.service.tools }} 个工具
                    </div>
                  </div>
                  <a-switch
                    :model-value="m.mounted"
                    @change="(v: string | number | boolean) => toggleServiceMount(m, Boolean(v))"
                  />
                </div>
              </div>
            </template>

            <!-- 知识库绑定 -->
            <template v-else-if="activeSection === 'knowledge'">
              <div class="row between mb12">
                <span class="small muted">已绑定 {{ knowledgeIds.length }} 个知识库，检索结果将带引用溯源</span>
                <span class="chip primary">多选</span>
              </div>
              <a-checkbox-group v-model="knowledgeIds" class="kb-list">
                <a-checkbox v-for="kb in knowledge" :key="kb.id" :value="kb.id" class="kb-item">
                  <div class="kb-main">
                    <b>{{ kb.name }}</b>
                    <div class="small muted">{{ kb.department }} · {{ kb.docs }} 文档 · {{ kb.retrieval }}</div>
                    <div class="mt8">
                      <span class="chip" :class="kb.visibility === '机密' ? 'danger' : ''">{{ kb.visibility }}</span>
                    </div>
                  </div>
                </a-checkbox>
              </a-checkbox-group>

              <div class="field mt16">
                <div class="field-h"><b>检索策略</b></div>
                <a-radio-group v-model="retrievalStrategy" type="button" size="small">
                  <a-radio value="混合检索">混合检索</a-radio>
                  <a-radio value="向量检索">向量检索</a-radio>
                  <a-radio value="关键词检索">关键词检索</a-radio>
                </a-radio-group>
              </div>
              <div class="field">
                <div class="field-h">
                  <b>召回权重</b>
                  <span class="small muted">向量召回占比 {{ Math.round(weight * 100) }}%</span>
                </div>
                <a-slider v-model="weight" :min="0" :max="1" :step="0.1" />
              </div>
            </template>

            <!-- 工作流引用 -->
            <template v-else-if="activeSection === 'workflow'">
              <div class="field">
                <div class="field-h"><b>选择已发布工作流</b><span class="small muted">流程即智能体，复杂多节点任务优先用工作流编排</span></div>
                <a-select v-model="workflowId" placeholder="选择一条已发布工作流" allow-clear style="width: 100%">
                  <a-option v-for="w in publishedWorkflows" :key="w.id" :value="w.id">
                    {{ w.name }}（{{ w.version }} · {{ w.status }}）
                  </a-option>
                </a-select>
              </div>
              <div v-if="referencedWorkflow" class="ref-card">
                <div class="row between">
                  <b>{{ referencedWorkflow.name }}</b>
                  <a-link @click="workflowId = ''">解除引用</a-link>
                </div>
                <div class="small muted mt8">{{ referencedWorkflow.description }}</div>
                <div class="row gap8 mt12 wrap">
                  <span class="chip primary">{{ referencedWorkflow.version }}</span>
                  <span class="chip">{{ referencedWorkflow.nodeCount }} 个节点</span>
                  <span class="chip">{{ referencedWorkflow.trigger }}</span>
                  <span v-if="referencedWorkflow.hitl" class="chip danger">含人工确认</span>
                </div>
              </div>
              <div v-else class="empty-box small">尚未引用工作流，智能体将按「Prompt + 模型 + 工具」单轮执行</div>
            </template>

            <!-- HITL 节点 -->
            <template v-else>
              <div v-if="hitlEnabled" class="notice warn">
                <icon-safe />
                高风险动作已开启人工确认：平台在工作流与运行引擎双侧校验，确认记录写入审计日志。
              </div>
              <div v-else class="notice info">
                <icon-info-circle />
                当前未开启人工确认。若智能体涉及对外发送、名单生成、超期转人工等动作，建议开启强制人工确认。
              </div>

              <div class="field">
                <div class="field-h"><b>开启高风险动作强制人工确认</b></div>
                <a-switch v-model="hitlEnabled">
                  <template #checked>已开启</template>
                  <template #unchecked>未开启</template>
                </a-switch>
              </div>

              <template v-if="hitlEnabled">
                <div class="field">
                  <div class="field-h"><b>确认点</b><span class="small muted">命中任一确认点时暂停并创建待确认任务</span></div>
                  <a-checkbox-group v-model="confirmPoints" class="confirm-points">
                    <a-checkbox value="对外发送前">对外发送前</a-checkbox>
                    <a-checkbox value="生成名单后">生成名单后</a-checkbox>
                    <a-checkbox value="超期转人工">超期转人工</a-checkbox>
                  </a-checkbox-group>
                </div>
                <div class="grid2">
                  <div class="field">
                    <div class="field-h"><b>确认人</b></div>
                    <a-select v-model="confirmer" style="width: 100%">
                      <a-option value="会议发起人">会议发起人</a-option>
                      <a-option value="部门负责人">部门负责人</a-option>
                      <a-option value="合规专员">合规专员</a-option>
                    </a-select>
                  </div>
                  <div class="field">
                    <div class="field-h"><b>超时时间（分钟）</b></div>
                    <a-input-number v-model="hitlTimeout" :min="5" :max="120" :step="5" style="width: 100%" />
                  </div>
                </div>
              </template>
            </template>
            </template>
          </div>
        </div>

        <!-- MCP 工具目录：按服务分组、可搜索、可多选，确定后才写回工作台 -->
        <a-modal
          v-model:visible="catalogVisible"
          title="从 MCP 服务目录选择工具"
          :width="760"
          :mask-closable="false"
          ok-text="确定"
          cancel-text="取消"
          @ok="applyToolCatalog"
        >
          <div class="catalog-bar">
            <a-input v-model="catalogKeyword" placeholder="搜索工具名或说明" allow-clear style="max-width: 280px">
              <template #prefix><icon-search /></template>
            </a-input>
            <span class="small muted">已选 {{ catalogChecked.length }} 个工具</span>
          </div>
          <div class="notice info mb12">
            <icon-info-circle />
            工具粒度为挂载范围，保存后即按此清单调用；工具级授权申请暂未接入，先按服务现有授权执行，不影响保存。
          </div>

          <a-spin :loading="catalogLoading" style="width: 100%">
            <div class="catalog-body">
              <div v-for="group in catalogGroups" :key="group.service.id" class="catalog-group">
                <div class="catalog-group-h">
                  <div class="row gap8">
                    <b>{{ group.service.name }}</b>
                    <span class="chip" :class="group.service.status === '已上架' ? 'success' : 'warning'">
                      {{ group.service.status }}
                    </span>
                    <span class="small muted mono">{{ serviceCodeOf(group.service) }}</span>
                  </div>
                  <a-link
                    v-if="group.selectable && group.tools.length"
                    @click="toggleCatalogService(group.service, group.tools.filter(t => t.enabled).map(t => toolRefOf(group.service, t.name)))"
                  >
                    全选 / 全不选
                  </a-link>
                  <span v-else class="small muted">服务未上架，暂不可挂载</span>
                </div>
                <a-checkbox-group
                  v-if="group.tools.length"
                  :model-value="catalogChecked"
                  class="catalog-tools"
                  @change="(v: (string | number | boolean)[]) => onCatalogGroupChange(group.service, v as string[])"
                >
                  <a-checkbox
                    v-for="tool in group.tools"
                    :key="tool.id"
                    :value="toolRefOf(group.service, tool.name)"
                    :disabled="!group.selectable || !tool.enabled"
                    class="catalog-tool"
                  >
                    <div class="catalog-tool-main">
                      <b class="mono">{{ tool.name }}</b>
                      <span v-if="!tool.enabled" class="chip">已停用</span>
                      <div class="small muted">{{ tool.description || tool.method }}</div>
                    </div>
                  </a-checkbox>
                </a-checkbox-group>
                <div v-else-if="toolsLoading[group.service.id]" class="small muted">工具清单拉取中…</div>
                <div v-else class="small muted">该服务暂无可选工具</div>
              </div>
              <div v-if="!catalogGroups.length" class="small muted">没有匹配的服务或工具</div>
            </div>
          </a-spin>
        </a-modal>

        <!-- 右：在线调试 -->
        <div class="panel debug">
          <div class="panel-h">
            <b>在线调试</b>
            <a-link @click="clearDebug">清空</a-link>
          </div>
          <div class="panel-b">
            <div class="field">
              <div class="field-h"><b>测试输入</b><span class="small muted">调试不消耗生产配额</span></div>
              <a-textarea
                v-model="debugInput"
                :rows="5"
                placeholder="例如：为明日季度经营分析会生成通知，24 人参会，5 人未回执"
              />
            </div>
            <a-button type="primary" long :loading="debugRunning" class="mt8" @click="runDebug">
              <template #icon><icon-play-arrow /></template>试运行
            </a-button>

            <div v-if="timeline.length" class="timeline">
              <div
                v-for="(t, i) in timeline"
                :key="i"
                class="tl-item"
                :class="{ wait: t.state === 'wait' }"
              >
                <div class="tl-label">{{ t.label }}</div>
                <div class="tl-detail">{{ t.detail }}</div>
              </div>
            </div>
            <div v-else class="empty-box small">输入测试内容后点击「试运行」，查看触发 → 检索 → 生成 → 确认链路</div>

            <div v-if="debugCostMs > 0" class="debug-metrics">
              <div class="metric">
                <span>Token 消耗</span>
                <b class="mono">{{ debugTokens.toLocaleString() }}</b>
              </div>
              <div class="metric">
                <span>耗时</span>
                <b class="mono">{{ debugCostMs }} ms</b>
              </div>
            </div>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 智能体工作台
 * 用户场景：开发者对单个智能体做 Prompt、模型、工具、知识库、工作流与 HITL 的低代码编排，
 * 并在右侧调试面板完成「试运行 → 看链路 → 调参 → 再试」的闭环。
 * 逻辑：按 route.params.id 拉取智能体；左侧导航切换中间表单；配置项仅保存在前端草稿态，
 *      发布动作通过 Message 模拟审批流反馈。
 * 后续接口：getAgent 替换为 GET /api/v1/agents/:id；模型/工具/知识库/工作流为只读资源；
 *          保存草稿 → PUT /api/v1/agents/:id/draft；试运行 → POST /api/v1/agents/:id/debug。
 */
import { computed, h, onMounted, reactive, ref } from 'vue'
import type { Component } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconBook, IconBranch, IconCode, IconDown, IconHistory, IconInfoCircle, IconLeft, IconPlayArrow,
  IconPlus, IconSafe, IconSave, IconSearch, IconSend, IconSettings, IconSwap,
  IconThunderbolt, IconTool, IconUndo
} from '@arco-design/web-vue/es/icon'
import type { Agent, KnowledgeBase, McpService, McpToolView, ModelItem, Workflow } from '@/types'
import { api } from '@/api'

const route = useRoute()
const router = useRouter()
const agentId = String(route.params.id || '')

const loading = ref(true)
const agent = ref<Agent | null>(null)
/** 当前在下拉框里选中的版本；等于 agent.version 时表示正在看当前版本 */
const version = ref('')

/* ---------------- 版本链 ---------------- */
interface VersionItemView { version: string; savedAt: string; operator: string; note: string }

const versionList = ref<VersionItemView[]>([])
const versionsLoading = ref(false)
/** 选中的历史版本快照（只读），为空表示正在看当前版本 */
const historySnapshot = ref<{ version: string; savedAt: string; operator: string; note: string; config: Record<string, unknown> } | null>(null)

/** 下拉选项：按版本号从新到旧排列，避免字符串排序把 v0.10 排到 v0.9 前面 */
const versionOptions = computed(() => {
  const seen = new Set<string>()
  const list: VersionItemView[] = []
  const push = (v: VersionItemView) => {
    if (!v?.version || seen.has(v.version)) return
    seen.add(v.version)
    list.push(v)
  }
  // 当前版本必须出现在列表首位，即使历史 JSON 缺失
  if (agent.value?.version) {
    push({ version: agent.value.version, savedAt: '', operator: '', note: '当前版本' })
  }
  versionList.value.forEach(push)
  return list.sort((a, b) => compareVersionDesc(a.version, b.version))
})

function parseVersionNum(v: string): number[] {
  const m = /^v(\d+)\.(\d+)$/.exec(v || '')
  return m ? [Number(m[1]), Number(m[2])] : [-1, -1]
}

function compareVersionDesc(a: string, b: string): number {
  const [a1, a2] = parseVersionNum(a)
  const [b1, b2] = parseVersionNum(b)
  return b1 - a1 || b2 - a2
}

/** 是否正在只读查看历史版本 */
const viewingHistory = computed(() => !!historySnapshot.value)

async function loadVersions() {
  if (!agentId) return
  versionsLoading.value = true
  try {
    versionList.value = await api.agentVersions(agentId)
  } catch {
    // 版本链读取失败不阻塞工作台主流程，仅退化为只显示当前版本
    versionList.value = []
  } finally {
    versionsLoading.value = false
  }
}

/** 切换版本：看当前版本则退出只读态，否则拉取该版本快照做只读展示 */
async function onVersionChange(value: unknown) {
  const target = String(value || '')
  if (!agent.value || !target || target === agent.value.version) {
    historySnapshot.value = null
    return
  }
  try {
    const snapshot = await api.agentVersion(agentId, target)
    historySnapshot.value = snapshot
    Message.info(`正在查看历史版本 ${target}（只读）`)
  } catch (error) {
    Message.error((error as Error).message || '该版本快照读取失败')
    version.value = agent.value.version
    historySnapshot.value = null
  }
}

function exitHistoryView() {
  historySnapshot.value = null
  version.value = agent.value?.version || ''
}

/** 回滚：把历史版本配置恢复为新的当前版本，保留完整追溯链 */
async function rollbackToViewed() {
  if (!historySnapshot.value || !agent.value) return
  const target = historySnapshot.value.version
  Modal.warning({
    title: '回滚版本',
    content: `将把「${agent.value.name}」恢复为 ${target} 的配置，并生成一个新版本记录。确定继续？`,
    hideCancel: false,
    okText: '确定回滚',
    onOk: async () => {
      try {
        const updated = await api.rollbackAgentVersion(agentId, target)
        Message.success(`已回滚到 ${target}，当前版本 ${updated.version}`)
        await refreshAgent(updated.id)
        await loadVersions()
        exitHistoryView()
      } catch (error) {
        Message.error((error as Error).message || '回滚失败')
      }
    }
  })
}

/* ---------------- 左侧配置项 ---------------- */
type SectionKey = 'prompt' | 'model' | 'tools' | 'knowledge' | 'workflow' | 'hitl'

interface SectionItem {
  key: SectionKey
  label: string
  icon: Component
  required?: boolean
}

const SECTIONS: SectionItem[] = [
  { key: 'prompt', label: 'Prompt 编排', icon: IconCode, required: true },
  { key: 'model', label: '模型选择', icon: IconSettings, required: true },
  { key: 'tools', label: '工具挂载', icon: IconTool },
  { key: 'knowledge', label: '知识库绑定', icon: IconBook },
  { key: 'workflow', label: '工作流引用', icon: IconBranch },
  { key: 'hitl', label: '人工确认节点', icon: IconSafe }
]

const activeSection = ref<SectionKey>('prompt')
const sectionTitle = computed(() => SECTIONS.find(s => s.key === activeSection.value)?.label || '')
const activeRequired = computed(() => !!SECTIONS.find(s => s.key === activeSection.value)?.required)

/* ---------------- Prompt 配置 ---------------- */
const systemPrompt = ref('')

/** 默认提示词：把智能体名称注入角色设定，保持一期演示可读性 */
function buildPrompt(name: string) {
  return `你是${name}，请严格依据输入完成任务…
【执行约束】
1. 只输出与任务相关的内容，不编造事实；
2. 优先引用已绑定知识库的检索结果，并标注引用来源；
3. 涉及对外发送、名单生成等高风险动作时，等待人工确认后再执行。`
}

/** 本次保存要指定的版本号：留空则后端自动递增 */
const customVersion = ref('')

/**
 * 保存配置并生成新版本。
 * 版本号默认自动递增；用户也可在弹窗里手动指定 v主.次 形式，由后端做格式与重复校验。
 */
async function saveVersion() {
  if (!agent.value) return
  const nextAuto = nextAutoVersion(agent.value.version)
  let input = ''
  const confirmed = await new Promise<boolean>((resolve) => {
    Modal.open({
      title: '保存配置',
      okText: '保存',
      hideCancel: false,
      onOk: () => { input = (customVersion.value || '').trim(); resolve(true); return true },
      onCancel: () => resolve(false),
      content: () => h('div', { class: 'save-version' }, [
        h('p', { style: { margin: '0 0 10px', color: 'var(--color-text-3)' } },
          '保存后会生成一个新版本，可随时回滚。'),
        h('label', { style: { display: 'block', marginBottom: '6px' } }, '版本号'),
        h('input', {
          class: 'arco-input arco-input-size-default',
          style: { width: '100%' },
          value: customVersion.value,
          placeholder: `留空自动递增为 ${nextAuto}`,
          onInput: (e: Event) => { customVersion.value = (e.target as HTMLInputElement).value }
        }),
        h('div', { style: { marginTop: '6px', fontSize: '12px', color: 'var(--color-text-3)' } },
          '格式为 v主.次，例如 v1.0；留空则自动递增。')
      ])
    })
  })
  if (!confirmed) return
  if (input && !/^v\d{1,3}\.\d{1,3}$/.test(input)) {
    Message.warning('版本号格式应为 v主.次，例如 v1.0')
    return
  }
  const saved = await persistAgent(input || undefined)
  if (saved) {
    Message.success(`配置已保存（${saved.version}）`)
    customVersion.value = ''
    await loadVersions()
    version.value = saved.version
    historySnapshot.value = null
  }
}

/** 预演后端自动递增结果，仅用于输入框提示 */
function nextAutoVersion(current: string): string {
  const m = /^v(\d+)\.(\d+)$/.exec(current || '')
  if (!m) return 'v0.2'
  return `v${m[1]}.${Number(m[2]) + 1}`
}

/** 版本对比：选两个真实存在的版本，展示后端算出的变更字段与配置差异 */
async function compareVersion() {
  const options = versionOptions.value
  if (options.length < 2) {
    Message.info('至少需要两个版本才能对比')
    return
  }
  const [left, right] = await new Promise<string[]>((resolve) => {
    let picked = [options[0].version, options[1].version]
    Modal.open({
      title: '选择要对比的两个版本',
      okText: '开始对比',
      hideCancel: false,
      onOk: () => { resolve(picked); return true },
      onCancel: () => resolve([]),
      content: () => h('div', { class: 'compare-picker' }, options.map((item, index) => h('div', {
        style: { marginBottom: '8px' }
      }, [
        h('label', { style: { display: 'flex', alignItems: 'center', gap: '8px', cursor: 'pointer' } }, [
          h('input', {
            type: 'checkbox',
            checked: index < 2,
            onChange: (e: Event) => {
              const checked = (e.target as HTMLInputElement).checked
              const next = new Set(picked)
              if (checked) next.add(item.version)
              else next.delete(item.version)
              if (next.size > 2) {
                Message.warning('最多选择两个版本')
                ;(e.target as HTMLInputElement).checked = false
                return
              }
              picked = [...next]
            }
          }),
          h('span', null, `${item.version}${item.note ? ' · ' + item.note : ''}`),
          h('span', { style: { color: 'var(--color-text-3)', marginLeft: 'auto' } }, item.savedAt)
        ])
      ])))
    })
  })
  if (left.length !== 2) return
  try {
    const diff = await api.compareAgentVersions(agentId, left[0], left[1])
    const changed = diff.changedFields || []
    Modal.info({
      title: `版本对比 ${diff.left} ↔ ${diff.right}`,
      content: () => h('div', null, [
        h('div', { style: { marginBottom: '10px' } }, changed.length
          ? `变更字段 ${changed.length} 个：${changed.join('、')}`
          : '两个版本的配置完全一致'),
        changed.map(key => h('div', { class: 'diff-row', style: { marginBottom: '10px' } }, [
          h('b', null, key),
          h('div', { class: 'small', style: { color: 'var(--color-text-3)' } }, diff.left),
          h('pre', { class: 'diff-box' }, String((diff.leftConfig as Record<string, unknown>)?.[key] ?? '（空）')),
          h('div', { class: 'small', style: { color: 'var(--color-text-3)' } }, diff.right),
          h('pre', { class: 'diff-box' }, String((diff.rightConfig as Record<string, unknown>)?.[key] ?? '（空）'))
        ]))
      ]),
      okText: '关闭'
    })
  } catch (error) {
    Message.error((error as Error).message || '版本对比失败')
  }
}

/** 把工作台配置写回后端智能体；customVersion 非空时按用户指定的版本号保存 */
async function persistAgent(customVersionValue?: string): Promise<Agent | null> {
  if (!agent.value) return null
  try {
    const updated = await api.updateAgent(agent.value.id, {
      prompt: systemPrompt.value,
      modelId: selectedModelId.value,
      tools: [...selectedToolRefs.value],
      knowledgeIds: knowledgeIds.value,
      workflowId: workflowId.value || undefined,
      hitl: hitlEnabled.value,
      version: customVersionValue || undefined,
      // 生成参数跟随智能体保存，刷新或换设备回来看还是这套调参
      temperature: params.temperature,
      topP: params.topP,
      maxTokens: params.maxTokens,
      frequencyPenalty: params.frequencyPenalty
    })
    agent.value = updated
    return updated
  } catch (error) {
    Message.error((error as Error).message || '保存失败')
    return null
  }
}

/* ---------------- 模型配置 ---------------- */
const models = ref<ModelItem[]>([])
const selectedModelId = ref('')
const currentModel = computed(() => models.value.find(m => m.id === selectedModelId.value))
const params = reactive({
  temperature: 0.7,
  topP: 0.9,
  maxTokens: 2048,
  frequencyPenalty: 0
})
/** 高级选项（Temperature / Top P / 频率惩罚）是否展开，纯界面状态，不落库 */
const advancedOpen = ref(false)

function selectModel(m: ModelItem) {
  if (m.status !== '启用') { Message.warning(`${m.name} 当前${m.status}，暂不可选`); return }
  selectedModelId.value = m.id
}

/* ---------------- 工具 / 知识库 / 工作流 ---------------- */
/** 用对象数组而非索引字典保存挂载态，避免 noUncheckedIndexedAccess 下的模板类型告警 */
const mcpMounts = ref<{ service: McpService; mounted: boolean }[]>([])
const mountedCount = computed(() => mcpMounts.value.filter(m => m.mounted).length)

/* ---------------- MCP 工具（工具级挂载） ---------------- */
/**
 * 已挂载工具的引用串，统一存成「服务码.工具名」。
 *
 * <p>后端 AgentBindingService.mcpToolsFor 正是按这个格式解析的（服务码 + 工具名精确匹配），
 * 所以前端所有写入都必须走 toolRefOf，不能存服务 ID 或裸工具名。</p>
 */
const selectedToolRefs = ref<string[]>([])
/** 服务 ID → 该服务下的工具清单，按需拉取后缓存，避免反复请求 */
const serviceTools = ref<Record<string, McpToolView[]>>({})
const toolsLoading = ref<Record<string, boolean>>({})

/** 工具名的「服务码.工具名」表示；服务没配 code 时退化为用服务 ID，保证引用唯一可解析 */
function serviceCodeOf(service: McpService): string {
  return (service.code && service.code.trim()) || service.id
}

function toolRefOf(service: McpService, toolName: string): string {
  return `${serviceCodeOf(service)}.${toolName}`
}

/** 已选工具按服务分组，供工作台回显「挂了哪些工具」 */
const mountedToolGroups = computed(() => mcpMounts.value
  .map(row => ({
    service: row.service,
    tools: selectedToolRefs.value
      .filter(ref => ref.startsWith(`${serviceCodeOf(row.service)}.`))
      .map(ref => ref.slice(serviceCodeOf(row.service).length + 1))
  }))
  .filter(group => group.tools.length > 0))

/** 按需拉取某服务的工具清单并缓存 */
async function ensureServiceTools(serviceId: string): Promise<McpToolView[]> {
  if (serviceTools.value[serviceId]) return serviceTools.value[serviceId]
  toolsLoading.value = { ...toolsLoading.value, [serviceId]: true }
  try {
    const list = await api.listMcpTools(serviceId)
    serviceTools.value = { ...serviceTools.value, [serviceId]: list }
    return list
  } catch {
    // 单个服务拉取失败不影响其他服务，弹窗里展示为「工具清单拉取失败」
    serviceTools.value = { ...serviceTools.value, [serviceId]: [] }
    return []
  } finally {
    toolsLoading.value = { ...toolsLoading.value, [serviceId]: false }
  }
}

/**
 * 切换某个服务的挂载：开启时把该服务全部工具一并勾上，关闭时清掉该服务下所有工具。
 * 这样服务级开关与工具级勾选永远一致，不会出现「服务开着但一个工具都没挂」的空挂载。
 */
async function toggleServiceMount(row: { service: McpService; mounted: boolean }, mounted: boolean) {
  row.mounted = mounted
  if (!mounted) {
    const prefix = `${serviceCodeOf(row.service)}.`
    selectedToolRefs.value = selectedToolRefs.value.filter(ref => !ref.startsWith(prefix))
    return
  }
  const tools = await ensureServiceTools(row.service.id)
  const refs = tools.filter(t => t.enabled).map(t => toolRefOf(row.service, t.name))
  selectedToolRefs.value = [...new Set([...selectedToolRefs.value, ...refs])]
  if (!refs.length) {
    Message.warning(`${row.service.name} 下没有已启用的工具可挂载，请先在开发者中心同步工具清单`)
  }
}

const knowledge = ref<KnowledgeBase[]>([])
const knowledgeIds = ref<string[]>([])
const retrievalStrategy = ref<KnowledgeBase['retrieval']>('混合检索')
const weight = ref(0.6)

const workflows = ref<Workflow[]>([])
const workflowId = ref('')
const publishedWorkflows = computed(() => workflows.value.filter(w => w.status === '已上线'))
const referencedWorkflow = computed(() => workflows.value.find(w => w.id === workflowId.value) || null)

/** 工具目录弹窗：按服务分组列出工具，支持搜索与多选 */
const catalogVisible = ref(false)
const catalogKeyword = ref('')
const catalogLoading = ref(false)
/** 弹窗内的临时勾选，点「确定」才写回 selectedToolRefs，取消不影响已保存内容 */
const catalogChecked = ref<string[]>([])

/** 目录数据：只展示未下架服务，工具清单按需拉取后合并 */
const catalogGroups = computed(() => mcpMounts.value
  .map(row => ({
    service: row.service,
    // 上架中的服务才能挂载；调试中/已下架的工具即便勾上也执行不了，按禁用展示
    selectable: row.service.status === '已上架',
    tools: (serviceTools.value[row.service.id] || [])
      .filter(tool => !catalogKeyword.value.trim()
        || tool.name.toLowerCase().includes(catalogKeyword.value.trim().toLowerCase())
        || (tool.description || '').toLowerCase().includes(catalogKeyword.value.trim().toLowerCase()))
  }))
  .filter(group => group.tools.length > 0 || !catalogKeyword.value.trim()))

function openToolCatalog() {
  catalogChecked.value = [...selectedToolRefs.value]
  catalogKeyword.value = ''
  catalogVisible.value = true
  void loadCatalogTools()
}

/** 拉取所有未下架服务的工具清单，弹窗打开后立刻就能按服务分组展示 */
async function loadCatalogTools() {
  catalogLoading.value = true
  try {
    await Promise.all(mcpMounts.value.map(row => ensureServiceTools(row.service.id)))
  } finally {
    catalogLoading.value = false
  }
}

/** 单个工具勾选变化：同步服务级开关，保证两处状态一致 */
function onCatalogToolChange(service: McpService, checked: boolean) {
  const row = mcpMounts.value.find(m => m.service.id === service.id)
  if (row) row.mounted = checked
}

/**
 * 某服务分组的勾选变化：写回临时勾选，并同步该服务的挂载开关。
 * 服务下只要还有被选的工具，服务开关就保持打开。
 */
function onCatalogGroupChange(service: McpService, checked: string[]) {
  const prefix = `${serviceCodeOf(service)}.`
  const others = catalogChecked.value.filter(ref => !ref.startsWith(prefix))
  catalogChecked.value = [...others, ...checked]
  onCatalogToolChange(service, checked.length > 0)
}

/** 服务整组全选/全不选 */
function toggleCatalogService(service: McpService, refs: string[]) {
  const set = new Set(catalogChecked.value)
  const allChecked = refs.length > 0 && refs.every(ref => set.has(ref))
  refs.forEach(ref => (allChecked ? set.delete(ref) : set.add(ref)))
  catalogChecked.value = [...set]
  onCatalogToolChange(service, !allChecked)
}

/** 保存时把弹窗选择写回工作台；弹窗关闭不落库，避免误操作直接生效 */
function applyToolCatalog() {
  selectedToolRefs.value = [...catalogChecked.value]
  catalogVisible.value = false
  const count = selectedToolRefs.value.length
  Message.success(count ? `已选择 ${count} 个 MCP 工具，保存草稿后生效` : '已清空 MCP 工具挂载')
}

/* ---------------- HITL 配置 ---------------- */
const hitlEnabled = ref(false)
const confirmPoints = ref<string[]>(['对外发送前', '生成名单后', '超期转人工'])
const confirmer = ref('会议发起人')
const hitlTimeout = ref(15)

/* ---------------- 右侧在线调试 ---------------- */
interface DebugStep {
  label: string
  detail: string
  state: 'done' | 'wait'
}

const debugInput = ref('')
const debugRunning = ref(false)
const timeline = ref<DebugStep[]>([])
const debugTokens = ref(0)
const debugCostMs = ref(0)

/** 在线调试：创建会话并调用模型路由，结果与用量均来自后端 */
async function runDebug() {
  if (debugRunning.value) return
  if (!debugInput.value.trim()) { Message.warning('请先输入测试内容'); return }
  if (!agent.value) { Message.warning('智能体尚未加载'); return }
  debugRunning.value = true
  timeline.value = []
  debugTokens.value = 0
  debugCostMs.value = 0

  const input = debugInput.value.trim()
  timeline.value.push({
    label: '触发',
    detail: `接收输入：${input.slice(0, 32)}${input.length > 32 ? '…' : ''}`,
    state: 'done'
  })
  try {
    const session = await api.startSession({
      agentId: agent.value.id,
      agentName: agent.value.name,
      modelId: selectedModelId.value || undefined,
      knowledgeBaseIds: knowledgeIds.value,
      // 生成参数随会话下发：调温、改长度后再次试运行会真实生效
      temperature: params.temperature,
      topP: params.topP,
      maxTokens: params.maxTokens,
      frequencyPenalty: params.frequencyPenalty
    })
    const result = await api.chatReply(session.id, input)
    const replies = result.session.messages.filter(m => m.role === 'assistant')
    timeline.value.push({
      label: 'LLM 生成',
      detail: `模型 ${currentModel.value?.name || '默认路由'} 返回：${(replies[replies.length - 1]?.content || '').slice(0, 80)}`,
      state: 'done'
    })
    timeline.value.push({
      label: '人工确认',
      detail: hitlEnabled.value ? '已开启人工确认策略，正式执行需确认后继续' : '未命中高风险动作，结果直接返回调用方',
      state: hitlEnabled.value ? 'wait' : 'done'
    })
    debugTokens.value = result.tokens
    debugCostMs.value = result.latencyMs
    Message.success('试运行完成，会话已保存到「我的工作」')
  } catch (error) {
    timeline.value.push({
      label: '调用失败',
      detail: (error as Error).message || '模型路由调用失败',
      state: 'wait'
    })
    Message.error((error as Error).message || '试运行失败')
  } finally {
    debugRunning.value = false
  }
}

function clearDebug() {
  debugInput.value = ''
  timeline.value = []
  debugTokens.value = 0
  debugCostMs.value = 0
}

/* ---------------- 发布动作：写入后端并按状态机流转 ---------------- */
/** 仅草稿 / 已下线允许编辑与提交审核 */
const canEdit = computed(() => !!agent.value && ['草稿', '已下线'].includes(agent.value.status))

async function saveDraft() {
  const saved = await persistAgent()
  if (saved) Message.success(`草稿已保存（${saved.version}）`)
}

async function submitReview() {
  if (!agent.value) return
  const saved = await persistAgent()
  if (!saved) return
  try {
    agent.value = await api.changeAgentStatus(agent.value.id, 'submit')
    Message.success('已提交审核，等待平台管理员审批')
  } catch (error) {
    Message.error((error as Error).message || '提交失败')
  }
}

/** 全量发布：仅审批通过进入灰度后可操作 */
/** 全量发布：仅审批通过进入灰度后可操作，发布前明确告知上线条件 */
function publishAgent() {
  if (!agent.value) return
  const current = agent.value
  Modal.confirm({
    title: '全量发布上线',
    content: () =>
      h('div', { style: 'line-height:1.8' }, [
        h('div', `确认将「${current.name}」从灰度中转为已上线？`),
        h('div', '前置条件：①审批中心已审核通过并进入灰度；②灰度试运行无阻断问题；③人工确认待办事项已处理。'),
        h('div', '发布后门户与控制台的上线数量将同步更新，后续可在工作台下线。')
      ]),
    okText: '全量发布',
    cancelText: '取消',
    onOk: async () => {
      try {
        agent.value = await api.changeAgentStatus(current.id, 'publish')
        Message.success('已全量发布上线，门户与控制台数量已同步')
      } catch (error) {
        Message.error((error as Error).message || '发布失败')
      }
    }
  })
}

/** 下线：灰度中 / 已上线可操作，下线后才能继续编辑 */
function offlineAgent() {
  if (!agent.value) return
  Modal.confirm({
    title: '下线智能体',
    content: `确认下线「${agent.value.name}」？下线后广场与运行入口将停止使用，配置可以继续修改。`,
    okText: '下线',
    okButtonProps: { status: 'warning' },
    cancelText: '取消',
    onOk: async () => {
      if (!agent.value) return
      try {
        agent.value = await api.changeAgentStatus(agent.value.id, 'offline')
        Message.success('已下线')
      } catch (error) {
        Message.error((error as Error).message || '下线失败')
      }
    }
  })
}

function statusClass(s: Agent['status']) {
  return s === '已上线' ? 'success' : s === '灰度中' ? 'warning' : s === '待审核' ? 'primary' : ''
}

/** 左侧配置项完成状态：给开发者明确的编排进度感知 */
function sectionState(key: SectionKey) {
  switch (key) {
    case 'prompt': return systemPrompt.value.trim() ? '已填写提示词' : '待填写'
    case 'model': return currentModel.value?.name || '未选择'
    case 'tools': return selectedToolRefs.value.length
      ? `${selectedToolRefs.value.length} 个工具`
      : '未挂载'
    case 'knowledge': return `${knowledgeIds.value.length} 个知识库`
    case 'workflow': return referencedWorkflow.value?.name || '未引用'
    case 'hitl': return hitlEnabled.value ? '强制人工确认' : '未开启'
  }
}

/** 该服务是否有任一已选工具 */
function hasToolsOfService(service: McpService): boolean {
  const prefix = `${serviceCodeOf(service)}.`
  return selectedToolRefs.value.some(ref => ref.startsWith(prefix))
}

/**
 * 兼容历史数据：早期版本把服务 ID 直接写进 tools，
 * 这里把它展开成「该服务下所有工具」的引用，避免旧智能体打开后工具消失。
 * 展开需要工具清单，故异步补全；失败时保持原样，不影响其他配置。
 */
async function hydrateLegacyServiceRefs() {
  const legacy = selectedToolRefs.value.filter(ref => mcpMounts.value.some(m => m.service.id === ref))
  if (!legacy.length) return
  // 记录展开前的快照：异步拉取期间用户若已改选工具，就放弃这次展开，不覆盖用户操作
  const snapshot = [...selectedToolRefs.value]
  const expanded: string[] = []
  for (const serviceId of legacy) {
    const row = mcpMounts.value.find(m => m.service.id === serviceId)
    if (!row) continue
    const tools = await ensureServiceTools(serviceId)
    expanded.push(...tools.filter(t => t.enabled).map(t => toolRefOf(row.service, t.name)))
  }
  if (selectedToolRefs.value.join('|') !== snapshot.join('|')) return
  selectedToolRefs.value = [...new Set([
    ...selectedToolRefs.value.filter(ref => !legacy.includes(ref)),
    ...expanded
  ])]
  mcpMounts.value = mcpMounts.value.map(row => ({ ...row, mounted: hasToolsOfService(row.service) }))
  if (expanded.length) Message.info(`已将旧版按服务挂载的记录展开为 ${expanded.length} 个具体工具，保存后即为新格式`)
}

/** 把智能体详情回填到工作台各配置项（首次加载与回滚后刷新共用） */
function applyAgentDetail(detail: Agent) {
  agent.value = detail
  version.value = detail.version
  systemPrompt.value = detail.prompt || buildPrompt(detail.name)
  // 优先使用后端已保存的模型；未配置时不擅自替用户选择
  selectedModelId.value = detail.modelId || ''
  // 工具回显：统一按「服务码.工具名」还原；历史数据里存的服务 ID 也兼容成「该服务全部工具」
  selectedToolRefs.value = [...(detail.tools || [])]
  mcpMounts.value = mcpMounts.value.map(row => ({
    ...row,
    mounted: hasToolsOfService(row.service)
  }))
  void hydrateLegacyServiceRefs()
  knowledgeIds.value = [...(detail.knowledgeIds || [])]
  workflowId.value = detail.workflowId && workflows.value.some(w => w.id === detail.workflowId && w.status === '已上线')
    ? detail.workflowId
    : ''
  hitlEnabled.value = detail.hitl
  // 生成参数回填：后端为空说明该智能体没调过参，保持界面默认值即可
  if (detail.temperature != null) params.temperature = detail.temperature
  if (detail.topP != null) params.topP = detail.topP
  if (detail.maxTokens != null) params.maxTokens = detail.maxTokens
  if (detail.frequencyPenalty != null) params.frequencyPenalty = detail.frequencyPenalty
}

/** 回滚后按 id 重新拉取并回填，保证界面展示的是回滚后的真实配置 */
async function refreshAgent(id: string) {
  const detail = await api.getAgent(id)
  if (detail) applyAgentDetail(detail)
}

onMounted(async () => {
  loading.value = true
  try {
    // 并行拉取工作台所需资源，减少等待时间
    const [detail, modelList, mcpList, kbList, wfList] = await Promise.all([
      api.getAgent(agentId),
      api.listModels(),
      api.listMcp(),
      api.listKnowledge(),
      api.listWorkflows()
    ])
    if (!detail) { agent.value = null; return }

    models.value = modelList
    mcpMounts.value = mcpList
      .filter(s => s.status !== '已下架')
      .map(s => ({ service: s, mounted: false }))
    knowledge.value = kbList
    workflows.value = wfList

    applyAgentDetail(detail)
    // 版本链单独加载：失败不影响工作台主体，下拉框至少保留当前版本
    void loadVersions()
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.head-left { display: flex; align-items: flex-start; gap: 10px; }
.title-row { flex-wrap: wrap; }
.workbench-grid { display: grid; grid-template-columns: 198px minmax(0, 1fr) 328px; gap: 14px; align-items: start; }

/* 左侧配置项 */
.nav-row {
  display: flex; align-items: center; gap: 9px; padding: 9px 8px;
  border-radius: 7px; cursor: pointer; margin-bottom: 2px;
}
.nav-row:hover { background: var(--fill-1); }
.nav-row.active { background: var(--brand-bg); }
.nav-ic {
  width: 26px; height: 26px; border-radius: 7px; flex: 0 0 26px;
  display: flex; align-items: center; justify-content: center;
  background: var(--fill-2); color: var(--ink-2); font-size: 14px;
}
.nav-row.active .nav-ic { background: var(--brand); color: #fff; }
.nav-t { font-size: 12.5px; font-weight: 600; display: flex; align-items: center; gap: 5px; }
.nav-s { font-size: 10.5px; color: var(--ink-3); margin-top: 2px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.req { font-size: 10px; color: var(--danger); background: var(--danger-bg); border-radius: 4px; padding: 0 4px; font-weight: 400; }

/* 历史版本只读视图 */
.version-view .acts-row { margin: 10px 0 14px; }
.version-view .chip { margin-right: 6px; }
.diff-box {
  margin: 4px 0 10px; padding: 8px 10px; border-radius: 6px;
  background: var(--fill-1); border: 1px solid var(--line-1);
  font-family: var(--mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px; white-space: pre-wrap; word-break: break-word; max-height: 180px; overflow: auto;
}

/* 中间表单 */
.main { min-height: 560px; }
.field { margin-bottom: 16px; }
.field:last-child { margin-bottom: 0; }
.field-h { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 8px; }
.field-h b { font-size: 13px; }
.acts-row { display: flex; gap: 8px; margin-top: 10px; flex-wrap: wrap; }

/* 模型卡片 */
.model-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.model-card {
  border: 1.5px solid var(--line); border-radius: 9px; padding: 11px 12px;
  cursor: pointer; transition: 0.16s; display: grid; gap: 6px;
}
.model-card:hover { border-color: var(--primary-3, #94bfff); }
.model-card.active { border-color: var(--brand); box-shadow: 0 0 0 3px rgba(22, 93, 255, 0.1); }
.model-card.disabled { opacity: 0.55; cursor: not-allowed; }
.model-name { font-size: 13.5px; }
.model-tags { display: flex; gap: 5px; flex-wrap: wrap; }
.param-row { display: flex; align-items: center; gap: 12px; margin-bottom: 10px; font-size: 12.5px; color: var(--ink-2); }
.param-row > span:first-child { width: 96px; flex: 0 0 96px; }
.param-val { width: 44px; text-align: right; color: var(--ink-1); }
/* 高级选项折叠头：只做展开收起，不改变任何保存口径 */
.adv-toggle {
  display: flex; align-items: center; gap: 6px; padding: 8px 0 4px;
  font-size: 12.5px; color: var(--ink-2); cursor: pointer; user-select: none;
}
.adv-toggle:hover { color: var(--primary-6, #165dff); }
.adv-toggle .arco-icon { transition: transform .15s ease; }
.adv-toggle .arco-icon.rotated { transform: rotate(90deg); }
.adv-body { padding-top: 6px; }

/* 工具 / 知识库 */
.mcp-list { display: grid; gap: 8px; }
.mcp-card { display: flex; align-items: center; gap: 12px; border: 1px solid var(--line); border-radius: 8px; padding: 11px 12px; }
.mcp-card.mounted { border-color: var(--primary-3, #94bfff); background: var(--brand-bg); }
.kb-list { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.kb-item {
  width: 100%; margin: 0; padding: 10px 12px; border: 1px solid var(--line);
  border-radius: 8px; align-items: flex-start; background: var(--panel-bg);
}
.kb-item :deep(.arco-checkbox-text) { margin-left: 8px; width: 100%; }
.kb-main b { font-size: 12.5px; display: block; }
.confirm-points { display: flex; flex-direction: column; gap: 8px; }
.ref-card { border: 1px solid var(--primary-3, #94bfff); background: var(--brand-bg); border-radius: 9px; padding: 13px 14px; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 0 12px; }

/* 右侧调试 */
.debug { position: sticky; top: 0; }
.timeline { margin-top: 14px; }
.tl-item { position: relative; padding: 0 0 14px 18px; border-left: 2px dashed var(--line); }
.tl-item:last-child { border-left-color: transparent; padding-bottom: 0; }
.tl-item::before {
  content: ''; position: absolute; left: -5px; top: 2px; width: 8px; height: 8px;
  border-radius: 50%; background: var(--brand);
}
.tl-item.wait::before { background: var(--warning); }
.tl-label { font-size: 12.5px; font-weight: 600; }
.tl-detail { font-size: 11.5px; color: var(--ink-3); line-height: 1.6; margin-top: 2px; }
.debug-metrics { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; margin-top: 14px; }
.metric {
  border: 1px solid var(--line-2); background: var(--fill-1); border-radius: 8px;
  padding: 9px 10px; display: flex; flex-direction: column; gap: 3px;
}
.metric span { font-size: 11px; color: var(--ink-3); }
.metric b { font-size: 14px; }

/* 已挂载工具回显：按服务分组展示具体工具名 */
.mounted-tools { display: grid; gap: 10px; }
.mounted-group {
  border: 1px solid var(--line); border-radius: 8px; padding: 10px 12px;
  background: var(--fill-1);
}
.tool-chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }

/* 工具目录弹窗 */
.catalog-bar { display: flex; align-items: center; gap: 12px; margin-bottom: 10px; }
.catalog-body { display: grid; gap: 12px; max-height: 52vh; overflow: auto; padding-right: 4px; }
.catalog-group { border: 1px solid var(--line); border-radius: 8px; padding: 10px 12px; }
.catalog-group-h { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.catalog-tools { display: grid; gap: 6px; margin-top: 8px; }
.catalog-tool { align-items: flex-start; }
.catalog-tool :deep(.arco-checkbox-text) { width: 100%; }
.catalog-tool-main b { font-size: 12.5px; }
.catalog-tool-main .chip { margin-left: 6px; }

@media (max-width: 1400px) {
  .workbench-grid { grid-template-columns: 190px minmax(0, 1fr); }
  .debug { grid-column: 1 / -1; position: static; }
}
@media (max-width: 1100px) {
  .workbench-grid { grid-template-columns: 1fr; }
  .model-grid, .kb-list { grid-template-columns: 1fr; }
}
</style>
