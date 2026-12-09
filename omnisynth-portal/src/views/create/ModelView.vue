<template>
  <div class="models">
    <div class="page-head">
      <div>
        <h1>模型管理</h1>
      </div>
      <div class="acts">
        <span v-if="serverMode" class="chip success">LiteLLM · {{ modeLabel || '已接入' }}</span>
        <a-button @click="openCustomModel">
          <template #icon><icon-plus /></template>自定义接入
        </a-button>
        <a-button :loading="pinging" @click="testConnection">
          <template #icon><icon-thunderbolt /></template>接入测试
        </a-button>
      </div>
    </div>

    <!-- 指标卡：模型可用性与今日运行成本 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">
          启用模型
          <div class="stat-icon"><icon-cloud /></div>
        </div>
        <div class="v">
          {{ metrics.enabled }}<small>/ {{ models.length }}</small>
        </div>
        <div class="d">禁用与维护中的模型不参与路由</div>
      </div>
      <div class="stat-card">
        <div class="k">
          今日调用
          <div class="stat-icon"><icon-thunderbolt /></div>
        </div>
        <div class="v">{{ metrics.calls.toLocaleString() }}<small>次</small></div>
        <div class="d">含文本、Embedding 与 Rerank 调用</div>
      </div>
      <div class="stat-card">
        <div class="k">
          平均延迟
          <div class="stat-icon"><icon-clock-circle /></div>
        </div>
        <div class="v">{{ metrics.avgLatency }}<small>ms</small></div>
        <div class="d">按启用模型算术平均</div>
      </div>
      <div class="stat-card">
        <div class="k">
          今日成本估算
          <div class="stat-icon"><icon-fire /></div>
        </div>
        <div class="v">¥{{ metrics.cost }}<small>元</small></div>
        <div class="d">按 800 / 400 tokens 估算</div>
      </div>
    </div>

    <!-- 模型清单：能力标签、私有化与合规属性决定可用数据等级，操作列仅允许正常状态模型启停 -->
    <div class="panel">
      <div class="panel-h">
        <div class="row gap8">
          <b>模型清单</b>
          <span v-if="selectedKeys.length" class="chip warning">已选 {{ selectedKeys.length }} 项</span>
          <span class="small muted">价格口径：元 / 千 tokens · 合规标签决定可承载的数据等级</span>
        </div>
        <a-button
          status="danger"
          :disabled="!selectedKeys.length"
          :loading="batchDeleting"
          @click="onBatchDelete"
        >
          <template #icon><icon-delete /></template>批量删除
        </a-button>
      </div>
      <a-table
        :data="models"
        :loading="loading"
        :pagination="false"
        row-key="id"
        :scroll="{ x: 1060 }"
        :row-selection="{ type: 'checkbox', showCheckedAll: true }"
        @selection-change="onSelectionChange"
      >
        <template #columns>
          <a-table-column title="厂商" data-index="provider" :width="100" />
          <a-table-column title="模型" :width="210">
            <template #cell="{ record }">
              <div class="tbl-title mono">
                {{ record.name }}
                <span v-if="record.baseUrl" class="chip primary custom-tag">自定义</span>
              </div>
              <div class="tbl-sub" v-if="record.baseUrl">
                {{ record.apiKeyMasked || '密钥未配置' }}
              </div>
            </template>
          </a-table-column>
          <a-table-column title="能力标签" :width="210">
            <template #cell="{ record }">
              <span v-for="cap in record.capabilities" :key="cap" class="chip primary cap-chip">{{
                cap
              }}</span>
            </template>
          </a-table-column>
          <a-table-column title="状态" :width="90">
            <template #cell="{ record }">
              <span class="chip" :class="statusClass(record.status)"
                ><span class="dot"></span>{{ record.status }}</span
              >
            </template>
          </a-table-column>
          <a-table-column title="今日调用" :width="100">
            <template #cell="{ record }"
              ><span class="mono">{{ record.callsToday.toLocaleString() }}</span></template
            >
          </a-table-column>
          <a-table-column title="平均延迟" :width="100">
            <template #cell="{ record }"
              ><span class="mono">{{ record.avgLatency }} ms</span></template
            >
          </a-table-column>
          <a-table-column title="操作" :width="300" fixed="right">
            <template #cell="{ record }">
              <a-button size="mini" @click="openEditModel(record)">
                编辑
              </a-button>
              <a-button
                size="mini"
                style="margin-left: 6px"
                :loading="trialingId === record.id"
                :disabled="record.status !== '启用'"
                @click="runTrial(record)"
              >
                试跑
              </a-button>
              <a-button
                size="mini"
                style="margin-left: 6px"
                :status="record.status === '启用' ? 'danger' : 'success'"
                :disabled="record.status === '维护中' || record.status === '已下线'"
                @click="onToggle(record.id)"
              >
                {{ record.status === '启用' ? '禁用' : '启用' }}
              </a-button>
              <a-button
                size="mini"
                status="danger"
                style="margin-left: 6px"
                @click="onDelete(record)"
              >
                移除
              </a-button>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <!-- Token 用量与成本：真实计量，配额为 0 表示不限制 -->
    <div class="panel mt16">
      <div class="panel-h">
        <b>Token 用量与成本</b>
        <span class="small muted">成本按输入/输出 Token 与单价实时折算 · 配额为 0 表示不限</span>
      </div>
      <a-table :data="usage" :pagination="false" row-key="id">
        <template #columns>
          <a-table-column title="模型" :width="200">
            <template #cell="{ record }">
              <b>{{ record.name }}</b>
              <div class="tbl-sub">{{ record.provider }} · {{ record.modelId }}</div>
            </template>
          </a-table-column>
          <a-table-column title="今日调用" :width="110">
            <template #cell="{ record }"><span class="mono">{{ record.callsToday }}</span></template>
          </a-table-column>
          <a-table-column title="输入 / 输出 Token" :width="190">
            <template #cell="{ record }">
              <span class="mono">{{ record.tokensIn }} / {{ record.tokensOut }}</span>
            </template>
          </a-table-column>
          <a-table-column title="配额使用" :width="200">
            <template #cell="{ record }">
              <a-progress
                :percent="record.tokenQuota > 0 ? Math.min(100, record.quotaUsedPercent) : 0"
                :show-text="false"
                size="small"
                :status="record.quotaUsedPercent >= 90 ? 'danger' : 'normal'"
              />
              <div class="small muted">
                {{ record.tokensUsed }} / {{ record.tokenQuota > 0 ? record.tokenQuota : '不限' }}
              </div>
            </template>
          </a-table-column>
          <a-table-column title="费用" :width="110">
            <template #cell="{ record }"><span class="mono">¥{{ record.cost }}</span></template>
          </a-table-column>
          <a-table-column title="操作" :width="110">
            <template #cell="{ record }">
              <a-link @click="openQuota(record)">调整配额</a-link>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <!-- 配额调整 -->
    <a-modal
      v-model:visible="quotaVisible"
      title="调整 Token 配额"
      :width="460"
      :on-before-ok="saveQuota"
      ok-text="保存"
      cancel-text="取消"
    >
      <a-form :model="{}" layout="vertical">
        <a-form-item :label="`模型：${quotaTarget?.name || ''}`">
          <a-input-number v-model="quotaValue" :min="0" :step="100000" style="width: 100%" />
        </a-form-item>
        <div class="small muted">填 0 表示不限制；已用 {{ quotaTarget?.tokensUsed ?? 0 }} Token</div>
      </a-form>
    </a-modal>

    <!-- 下半区：左侧调用量图表用于识别主力模型，右侧路由策略说明平台如何自动择模与兜底 -->
    <div class="model-grid mt16">
      <div class="panel">
        <div class="panel-h">
          <b>各模型今日调用量</b>
          <span class="small muted">单位：次</span>
        </div>
        <div class="panel-b">
          <BaseChart :option="callsOption" height="260px" />
        </div>
      </div>

      <!-- 路由策略：静态说明智能路由、故障转移与限流保护的生效规则，不提供在线编辑 -->
      <div class="panel">
        <div class="panel-h">
          <b>路由策略</b>
          <span class="chip primary">自动生效</span>
        </div>
        <div class="panel-b policy-list">
          <div v-for="p in policies" :key="p.title" class="policy-item">
            <div class="policy-ic"><component :is="p.icon" /></div>
            <div class="flex1">
              <b>{{ p.title }}</b>
              <p>{{ p.desc }}</p>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 自定义模型接入：参照 Trae「添加模型」的信息结构，只采集地址、模型与密钥三要素 -->
    <a-modal
      v-model:visible="customVisible"
      :title="editingId ? '编辑模型配置' : '自定义模型'"
      :width="620"
      :footer="false"
      :mask-closable="false"
      @cancel="resetCustomForm"
    >
      <div class="cm-form">
        <div class="cm-row">
          <div class="cm-label">API 格式 <span class="req">*</span></div>
          <a-select v-model="customForm.apiFormat" class="w-full">
            <a-option value="OpenAI">OpenAI Chat Completions 兼容格式</a-option>
          </a-select>
          <div class="field-hint">
            支持 OpenAI Chat Completions 协议的服务，例如 OpenAI、DeepSeek、通义千问、vLLM、Ollama 等。
          </div>
        </div>

        <div class="cm-row">
          <div class="cm-label">自定义请求地址 <span class="req">*</span></div>
          <a-input
            v-model="customForm.baseUrl"
            placeholder="https://api.openai.com/v1"
            allow-clear
          />
          <div class="field-hint">
            请填写兼容 OpenAI API 的服务端点地址，不要以斜杠结尾；/chat/completions 会自动补全到地址末尾。
          </div>
        </div>

        <div class="cm-grid2">
          <div class="cm-row">
            <div class="cm-label">模型 ID <span class="req">*</span></div>
            <a-input v-model="customForm.modelId" placeholder="例如 gpt-4.1-mini" allow-clear />
            <div class="field-hint">供应商文档中的模型标识，用于实际请求。</div>
          </div>
          <div class="cm-row">
            <div class="cm-label">模型展示名称</div>
            <a-input
              v-model="customForm.name"
              placeholder="选填，默认使用模型 ID"
              :max-length="64"
              show-word-limit
              allow-clear
            />
            <div class="field-hint">平台内展示名称，不影响请求参数。</div>
          </div>
        </div>

        <div class="cm-row">
          <div class="cm-label">API 密钥 <span v-if="!editingId" class="req">*</span></div>
          <a-input-password
            v-model="customForm.apiKey"
            :placeholder="editingId ? '留空则保持原密钥不变' : 'sk-...'"
            allow-clear
          />
          <div class="field-hint">
            密钥使用 AES-256-GCM 加密存储，仅用于调用该模型，页面与接口均不回显明文。
          </div>
        </div>

        <div class="adv-head" @click="advanced = !advanced">
          <icon-down v-if="advanced" />
          <icon-right v-else />
          高级配置
          <span class="small muted">模型系列、上下文窗口</span>
        </div>

        <div v-if="advanced" class="adv-body">
          <div class="cm-row">
            <div class="cm-label">模型系列</div>
            <a-select
              v-model="customForm.modelSeries"
              placeholder="选择或输入模型系列"
              allow-create
              allow-clear
            >
              <a-option value="GPT">GPT</a-option>
              <a-option value="DeepSeek">DeepSeek</a-option>
              <a-option value="通义千问">通义千问</a-option>
              <a-option value="Claude">Claude</a-option>
              <a-option value="自定义">自定义</a-option>
            </a-select>
          </div>
          <div class="cm-row">
            <div class="cm-label">上下文窗口（输入）</div>
            <a-input v-model="customForm.contextWindowIn" placeholder="例如 128K" allow-clear />
            <div class="ctx-presets">
              <span
                v-for="v in INPUT_PRESETS"
                :key="v"
                class="chip"
                :class="{ primary: customForm.contextWindowIn === v }"
                @click="customForm.contextWindowIn = v"
              >{{ v }}</span>
            </div>
          </div>
          <div class="cm-row">
            <div class="cm-label">上下文窗口（输出）</div>
            <a-input v-model="customForm.contextWindowOut" placeholder="例如 16K" allow-clear />
            <div class="ctx-presets">
              <span
                v-for="v in OUTPUT_PRESETS"
                :key="v"
                class="chip"
                :class="{ primary: customForm.contextWindowOut === v }"
                @click="customForm.contextWindowOut = v"
              >{{ v }}</span>
            </div>
          </div>
        </div>

        <div
          v-if="connectionResult"
          class="conn-result"
          :class="connectionResult.ok ? 'ok' : 'bad'"
        >
          <icon-check-circle v-if="connectionResult.ok" />
          <icon-close-circle v-else />
          {{ connectionResult.message }}<span v-if="connectionResult.latencyMs">（{{ connectionResult.latencyMs }}ms）</span>
        </div>

        <div class="cm-foot">
          <div class="small muted">连通性测试会发起一次真实请求，可能消耗少量模型 Token。</div>
          <div class="cm-actions">
            <a-button @click="resetCustomForm">重置</a-button>
            <a-button :loading="testingCustom" @click="testCustomConnection">测试连通性</a-button>
            <a-button type="primary" :loading="savingCustom" @click="submitCustomModel">{{ editingId ? '保存配置' : '添加模型' }}</a-button>
          </div>
        </div>
      </div>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / 模型管理
 * 页面职责：统一纳管外部大模型，展示能力标签、上下文窗口、私有化与合规属性、
 *           调用量/延迟/成本，并支持启用或禁用模型。
 * 用户场景：平台管理员按任务能力、数据合规与成本预算选择模型，异常时依赖路由策略自动转移。
 * 数据来源：runtime.listModels / createModel / deleteModel / toggleModel / testModel / pingModels。
 * 关键交互：自定义模型接入（地址 + 模型 ID + 密钥）、连通性测试、启停、试跑、调用量图表。
 * 路由口径（P2-D）：内置模型统一经 LiteLLM 网关；自定义模型使用自身地址与密钥直连，
 *           即使平台网关处于 mock 模式也会真实调用该模型。
 */
import { computed, h, onMounted, onUnmounted, ref } from 'vue'
import type { EChartsOption } from 'echarts'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconCheckCircle,
  IconCloseCircle,
  IconCloud,
  IconClockCircle,
  IconDelete,
  IconDown,
  IconFire,
  IconPlus,
  IconRefresh,
  IconRight,
  IconSafe,
  IconSwap,
  IconThunderbolt,
} from '@arco-design/web-vue/es/icon'
import BaseChart from '@/components/BaseChart.vue'
import { runtime, runtimeAvailable } from '@/api/runtime'
import { api, type ModelCostReport, type ModelUsageView } from '@/api'
import type { ModelConnectionResult, ModelItem } from '@/types'

// 模型全量清单：指标卡、表格与调用量图表共用该数据
const models = ref<ModelItem[]>([])
// Token 用量与成本：来自 /models/usage 与 /models/cost-report
const usage = ref<ModelUsageView[]>([])
const costReport = ref<ModelCostReport | null>(null)
const quotaVisible = ref(false)
const quotaTarget = ref<ModelUsageView | null>(null)
const quotaValue = ref(0)
// 表格加载标记，首次请求完成前展示占位
const loading = ref(true)
// 接入测试进行中标记，避免管理员重复点击触发多次模拟 ping
const pinging = ref(false)
// 后端连通标记：控制顶部 LiteLLM 状态徽标与重试入口
const serverMode = ref(false)
// LiteLLM 运行模式：mock / live，接入测试后回填
const modeLabel = ref('')
// 正在试跑的模型 ID，用于按钮加载态
const trialingId = ref('')
// 表格勾选的模型 ID：批量删除使用
const selectedKeys = ref<string[]>([])
const batchDeleting = ref(false)

/** 表格勾选变化：统一转为字符串 ID，兼容 Table 的 number 键 */
function onSelectionChange(keys: (string | number)[]) {
  selectedKeys.value = keys.map(String)
}

/* ============ 自定义模型接入 ============ */
const customVisible = ref(false)
const advanced = ref(false)
const savingCustom = ref(false)
const testingCustom = ref(false)
const connectionResult = ref<ModelConnectionResult | null>(null)
const INPUT_PRESETS = ['128K', '256K', '512K', '1M']
const OUTPUT_PRESETS = ['4K', '16K', '32K', '128K']
const customForm = ref({
  apiFormat: 'OpenAI',
  baseUrl: '',
  modelId: '',
  name: '',
  apiKey: '',
  modelSeries: '',
  contextWindowIn: '',
  contextWindowOut: '',
})
/** 编辑中的模型 ID：非空表示编辑模式（复用自定义接入弹窗），为空表示新增接入 */
const editingId = ref('')

/** 地址统一去掉尾部斜杠，与后端保存口径一致 */
function normalizedBaseUrl() {
  return customForm.value.baseUrl.trim().replace(/\/+$/, '')
}

/** 打开接入弹窗：清空上一次填写与测试结果 */
function openCustomModel() {
  resetCustomForm()
  customVisible.value = true
}

/** 打开编辑弹窗：回填模型当前配置，密钥不回显（仅掩码），留空表示沿用原密钥 */
function openEditModel(record: ModelItem) {
  resetCustomForm()
  editingId.value = record.id
  customForm.value.apiFormat = record.apiFormat || 'OpenAI'
  customForm.value.baseUrl = record.baseUrl || ''
  customForm.value.modelId = record.modelId || ''
  customForm.value.name = record.name
  customForm.value.modelSeries = record.modelSeries || ''
  customForm.value.contextWindowIn = record.contextWindowIn || ''
  customForm.value.contextWindowOut = record.contextWindowOut || ''
  customVisible.value = true
}

function resetCustomForm() {
  Object.assign(customForm.value, {
    apiFormat: 'OpenAI',
    baseUrl: '',
    modelId: '',
    name: '',
    apiKey: '',
    modelSeries: '',
    contextWindowIn: '',
    contextWindowOut: '',
  })
  editingId.value = ''
  advanced.value = false
  connectionResult.value = null
}

/** 表单校验：地址、模型 ID、密钥为必填；地址必须是 http(s) */
function validateCustom(): boolean {
  if (!normalizedBaseUrl()) {
    Message.warning('请填写自定义请求地址')
    return false
  }
  if (!/^https?:\/\//i.test(normalizedBaseUrl())) {
    Message.warning('请求地址必须以 http:// 或 https:// 开头')
    return false
  }
  if (!customForm.value.modelId.trim()) {
    Message.warning('请填写模型 ID')
    return false
  }
  // API 密钥：新增接入必填；编辑模式留空表示沿用原密钥
  if (!editingId.value && !customForm.value.apiKey.trim()) {
    Message.warning('请填写 API 密钥')
    return false
  }
  return true
}

/** 连通性测试：使用表单参数发起一次最小真实请求 */
async function testCustomConnection() {
  if (!validateCustom()) return
  // 编辑模式下原密钥不回显，测试需真实密钥，提示管理员填写后再测
  if (editingId.value && !customForm.value.apiKey.trim()) {
    Message.warning('编辑模式下请填写 API 密钥后再测试连通性')
    return
  }
  testingCustom.value = true
  connectionResult.value = null
  try {
    connectionResult.value = await runtime.testModelConnection({
      baseUrl: normalizedBaseUrl(),
      apiKey: customForm.value.apiKey.trim(),
      modelId: customForm.value.modelId.trim(),
      apiFormat: customForm.value.apiFormat,
    })
    if (connectionResult.value.ok) {
      Message.success(connectionResult.value.message)
    } else {
      Message.warning(connectionResult.value.message)
    }
  } catch (e) {
    Message.error((e as Error).message || '连通性测试失败')
  } finally {
    testingCustom.value = false
  }
}

/** 提交：新增接入后端加密保存密钥并返回掩码；编辑模式走增量更新，密钥留空沿用原密钥 */
async function submitCustomModel() {
  if (!validateCustom()) return
  savingCustom.value = true
  try {
    if (editingId.value) {
      await runtime.updateModel(editingId.value, {
        provider: '自定义',
        name: customForm.value.name.trim() || undefined,
        modelId: customForm.value.modelId.trim(),
        apiFormat: customForm.value.apiFormat,
        baseUrl: normalizedBaseUrl(),
        // 密钥留空不传，后端沿用原密钥
        apiKey: customForm.value.apiKey.trim() || undefined,
        modelSeries: customForm.value.modelSeries || undefined,
        contextWindowIn: customForm.value.contextWindowIn || undefined,
        contextWindowOut: customForm.value.contextWindowOut || undefined,
      })
      models.value = await runtime.listModels()
      customVisible.value = false
      Message.success('模型配置已保存')
      return
    }
    await runtime.createModel({
      provider: '自定义',
      name: customForm.value.name.trim() || undefined,
      modelId: customForm.value.modelId.trim(),
      apiFormat: customForm.value.apiFormat,
      baseUrl: normalizedBaseUrl(),
      apiKey: customForm.value.apiKey.trim(),
      modelSeries: customForm.value.modelSeries || undefined,
      contextWindowIn: customForm.value.contextWindowIn || undefined,
      contextWindowOut: customForm.value.contextWindowOut || undefined,
      capabilities: ['文本生成'],
    })
    models.value = await runtime.listModels()
    customVisible.value = false
    Message.success('自定义模型已接入')
  } catch (e) {
    Message.error((e as Error).message || (editingId.value ? '保存失败' : '接入失败'))
  } finally {
    savingCustom.value = false
  }
}

/** 移除模型：平台原生与自定义模型均可移除，移除后不再参与路由 */
function onDelete(record: ModelItem) {
  Modal.confirm({
    title: '移除模型',
    content: `确认从模型清单移除「${record.name}」？移除后将无法通过模型路由调用该模型。`,
    okText: '移除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        models.value = await runtime.deleteModel(record.id)
        selectedKeys.value = selectedKeys.value.filter((k) => models.value.some((m) => m.id === k))
        Message.success('模型已移除')
      } catch (e) {
        Message.error((e as Error).message || '移除失败')
      }
    },
  })
}

/** 批量移除：一次提交全部勾选模型，后端逐个写审计 */
function onBatchDelete() {
  const ids = [...selectedKeys.value]
  if (!ids.length) return
  Modal.confirm({
    title: '批量移除模型',
    content: `确认移除已选中的 ${ids.length} 个模型？原生与自定义模型都会从清单删除，且不再参与路由。`,
    okText: '移除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      batchDeleting.value = true
      try {
        models.value = await runtime.batchDeleteModels(ids)
        selectedKeys.value = []
        Message.success(`已移除 ${ids.length} 个模型`)
      } catch (e) {
        Message.error((e as Error).message || '批量移除失败')
      } finally {
        batchDeleting.value = false
      }
    },
  })
}

/** 打开配额调整弹窗 */
function openQuota(model: ModelUsageView) {
  quotaTarget.value = model
  quotaValue.value = model.tokenQuota
  quotaVisible.value = true
}

/** 保存配额并刷新用量清单 */
async function saveQuota(): Promise<boolean> {
  if (!quotaTarget.value) return false
  try {
    await api.setModelQuota(quotaTarget.value.id, quotaValue.value)
    const [usageList, report] = await Promise.all([api.modelUsage(), api.modelCostReport()])
    usage.value = usageList
    costReport.value = report
    Message.success('配额已更新')
    return true
  } catch (e) {
    Message.error((e as Error).message || '配额更新失败')
    return false
  }
}

/** 头部指标：启用模型数、今日总调用、启用模型平均延迟与今日成本估算 */
const metrics = computed(() => {
  const enabledModels = models.value.filter((m) => m.status === '启用')
  const calls = models.value.reduce((sum, m) => sum + m.callsToday, 0)
  const latencyBase = enabledModels.filter((m) => m.avgLatency > 0)
  const avgLatency = latencyBase.length
    ? Math.round(latencyBase.reduce((sum, m) => sum + m.avgLatency, 0) / latencyBase.length)
    : 0
  // 成本来自后端按真实 Token 用量折算，避免前端估算口径漂移
  const cost = costReport.value?.totalCost ?? 0
  return { enabled: enabledModels.length, calls, avgLatency, cost: cost.toFixed(2) }
})

// 路由策略文案：解释网关在择模、故障与限流场景下的默认行为，便于管理员理解成本与可用性取舍
const policies = [
  {
    title: '智能路由',
    icon: IconSwap,
    desc: '按任务类型、上下文长度、成本预算与模型能力自动择模，命中规则时优先走指定模型。',
  },
  {
    title: '故障转移',
    icon: IconRefresh,
    desc: '主模型超时或返回 5xx 时自动切换备用模型，最多重试 2 次，并写入降级审计日志。',
  },
  {
    title: '限流保护',
    icon: IconSafe,
    desc: '按租户 / 密钥设置 QPS 与并发上限，超出后排队或降级到小模型，避免拖垮网关。',
  },
]

/** 模型状态配色：启用可用、维护中告警、已下线高危，禁用状态默认中性 */
function statusClass(s: ModelItem['status']): string {
  return s === '启用' ? 'success' : s === '维护中' ? 'warning' : s === '已下线' ? 'danger' : ''
}

/** 图表：横向柱状图，按调用量升序排列，使最高值显示在顶部 */
const callsOption = computed<EChartsOption>(() => {
  // 过滤零调用模型，避免空柱占位；升序后配合类目轴自下而上渲染，最高值落在顶部
  const ranking = models.value
    .filter((m) => m.callsToday > 0)
    .sort((a, b) => a.callsToday - b.callsToday)
  return {
    grid: { top: 10, left: 8, right: 30, bottom: 6, containLabel: true },
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    xAxis: {
      type: 'value',
      splitLine: { lineStyle: { color: '#f2f3f5' } },
      axisLabel: { color: '#86909c', fontSize: 11 },
    },
    yAxis: {
      type: 'category',
      data: ranking.map((m) => m.name),
      axisLine: { lineStyle: { color: '#e5e6eb' } },
      axisTick: { show: false },
      axisLabel: { color: '#4e5969', fontSize: 11 },
    },
    // 单系列柱状图聚焦调用量对比，圆角只在右侧，强调从 0 到调用量的增长方向
    series: [
      {
        type: 'bar',
        data: ranking.map((m) => m.callsToday),
        barWidth: 12,
        itemStyle: { color: '#165dff', borderRadius: [0, 6, 6, 0] },
        emphasis: { itemStyle: { color: '#4080ff' } },
      },
    ],
  }
})

/** 启用/禁用模型：接口返回最新列表后回写，并按切换后的状态给出提示 */
async function onToggle(id: string) {
  try {
    models.value = await runtime.toggleModel(id)
    const item = models.value.find((m) => m.id === id)
    if (item) {
      Message.success(`「${item.name}」已${item.status === '启用' ? '启用' : '禁用'}`)
    }
  } catch (e) {
    Message.error((e as Error).message || '状态切换失败')
  }
}

/** 单模型试跑：后端模式下真实调用 LiteLLM 路由，并展示回答、耗时与 Token */
async function runTrial(record: ModelItem) {
  if (record.status !== '启用') {
    Message.warning('仅启用模型可以试跑')
    return
  }
  if (!serverMode.value) {
    Message.warning('后端服务不可用，无法试跑模型')
    return
  }
  trialingId.value = record.id
  try {
    const res = await runtime.testModel({
      model: record.modelId || record.name,
      prompt: '请用一句话说明你能做什么',
    })
    const refs = res.contextHits?.length
      ? `\n引用：${res.contextHits.map((c) => `${c.docName} 第${c.chunkNo}段`).join('；')}`
      : ''
    Modal.info({
      title: `模型试跑 · ${res.modelName}`,
      content: () =>
        h(
          'div',
          { style: 'white-space: pre-wrap; line-height: 1.75; max-height: 360px; overflow: auto' },
          `${res.content}\n\n耗时 ${res.latencyMs}ms · tokens ${res.usage.totalTokens}`
            + `${res.fallback ? ' · 已触发故障转移' : ''}${refs}`,
        ),
    })
  } catch (e) {
    Message.error((e as Error).message || '试跑失败')
  } finally {
    trialingId.value = ''
    // 试跑本身就是一次真实调用，立即同步最新调用量与延迟
    void refreshMetrics()
  }
}

/** 接入测试：后端模式真实检查 LiteLLM 连通性，否则模拟 ping 全部启用模型 */
async function testConnection() {
  const enabled = models.value.filter((m) => m.status === '启用')
  if (!enabled.length) {
    Message.warning('暂无启用模型，无法执行接入测试')
    return
  }
  pinging.value = true
  if (serverMode.value) {
    try {
      const res = await runtime.pingModels()
      modeLabel.value = res.mode
      if (res.ok) {
        Message.success(`接入测试通过：${res.message}`)
      } else {
        Message.warning(`接入测试未通过：${res.message}`)
      }
    } catch (e) {
      Message.error((e as Error).message || '接入测试失败')
    } finally {
      pinging.value = false
    }
    return
  }
  pinging.value = false
  Message.warning('后端服务不可用，无法执行接入测试')
}

// 首次进入拉取模型清单（含平台内置与自定义接入模型）
// 今日调用与平均延迟来自后端 LlmModelEntity，每次真实模型调用由 recordOutcome 累计，
// 页面通过轮询保持与后端实时同步；页面隐藏时暂停，回落前台立即刷新一次。
let metricsTimer: number | undefined

/** 静默刷新模型清单：只更新数据不触发表格 loading，避免轮询时闪烁 */
async function refreshMetrics() {
  if (document.visibilityState !== 'visible' || !serverMode.value) return
  try {
    models.value = await runtime.listModels()
  } catch {
    // 轮询失败不打断页面，等待下一轮重试
  }
}

onMounted(async () => {
  try {
    serverMode.value = await runtimeAvailable()
    const [modelList, usageList, report] = await Promise.all([
      runtime.listModels(),
      api.modelUsage().catch(() => [] as ModelUsageView[]),
      api.modelCostReport().catch(() => null)
    ])
    models.value = modelList
    usage.value = usageList
    costReport.value = report
  } catch (e) {
    Message.error((e as Error).message || '模型清单加载失败')
  } finally {
    loading.value = false
  }
  // 每 15 秒同步一次调用指标；标签页重新可见时立即刷新
  metricsTimer = window.setInterval(refreshMetrics, 15000)
  document.addEventListener('visibilitychange', refreshMetrics)
})

onUnmounted(() => {
  if (metricsTimer) window.clearInterval(metricsTimer)
  document.removeEventListener('visibilitychange', refreshMetrics)
})
</script>

<style scoped>
.cap-chip {
  margin-right: 4px;
  margin-bottom: 3px;
}
.model-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.policy-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.policy-item {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  padding: 11px 12px;
  border: 1px solid var(--line-2);
  border-radius: 8px;
  background: var(--fill-1);
}
.policy-ic {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  flex: 0 0 30px;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--brand-bg);
  color: var(--brand);
  font-size: 15px;
}
.policy-item b {
  font-size: 12.5px;
}
.policy-item p {
  font-size: 11.5px;
  color: var(--ink-2);
  line-height: 1.65;
  margin-top: 4px;
}
/* ============ 自定义模型接入弹窗 ============ */
.w-full {
  width: 100%;
}
.custom-tag {
  margin-left: 6px;
  padding: 0 5px;
  font-size: 10px;
  vertical-align: 1px;
}
.cm-form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.cm-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.cm-grid2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}
.cm-label {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-1);
}
.req {
  color: #f53f3f;
}
.field-hint {
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--ink-3);
}
.adv-head {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 9px 0;
  border-top: 1px solid var(--line-2);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  user-select: none;
}
.adv-head .muted {
  margin-left: auto;
  font-weight: 400;
}
.adv-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 4px 0 2px;
}
.ctx-presets {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 2px;
}
.ctx-presets .chip {
  cursor: pointer;
}
.conn-result {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border-radius: 8px;
  font-size: 12px;
}
.conn-result.ok {
  background: var(--success-bg);
  color: #008a2e;
}
.conn-result.bad {
  background: var(--danger-bg);
  color: #cb2634;
}
.cm-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 14px;
  border-top: 1px solid var(--line-2);
}
.cm-actions {
  display: flex;
  flex-shrink: 0;
  gap: 8px;
}
@media (max-width: 1100px) {
  .model-grid {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 720px) {
  .cm-grid2 {
    grid-template-columns: 1fr;
  }
  .cm-foot {
    flex-direction: column;
    align-items: stretch;
  }
  .cm-actions {
    justify-content: flex-end;
  }
}
</style>
