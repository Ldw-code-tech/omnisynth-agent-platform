<template>
  <div class="mcp">
    <div class="page-head">
      <div>
        <h1>MCP 服务</h1>
        <div class="small muted mt6">
          智能体能引用的一切能力都在这里：MCP 服务、组件、原子能力统一纳管，注册、看工具、调试、体检、上下架都在服务详情里完成
        </div>
      </div>
      <div class="acts">
        <a-dropdown trigger="click" @select="onAddSelect">
          <a-button type="primary">
            <template #icon><icon-plus /></template>添加服务<icon-down class="ml4" />
          </a-button>
          <template #content>
            <a-doption value="market">
              <b>从连接器添加</b>
              <div class="dd-desc">已接入的第三方应用，授权后工具自动进网关</div>
            </a-doption>
            <a-doption value="import">
              <b>从代码仓库导入工具</b>
              <div class="dd-desc">粘贴 Git 地址，自动识别仓库里的 MCP 工具</div>
            </a-doption>
            <a-doption value="skill">
              <b>从代码仓库导入技能</b>
              <div class="dd-desc">扫描仓库里的 SKILL.md，批量导入为技能</div>
            </a-doption>
            <a-doption value="builder">
              <b>自己构建 Server</b>
              <div class="dd-desc">定义工具 → 评审 → 生成代码 → 注册</div>
            </a-doption>
            <a-doption value="manual">
              <b>手动填写地址</b>
              <div class="dd-desc">已有 MCP 服务，直接填端点和鉴权</div>
            </a-doption>
          </template>
        </a-dropdown>
        <a-button :loading="loading" @click="loadAll">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
      </div>
    </div>

    <!-- 指标卡：网关规模与调用健康度 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">
          服务总数
          <div class="stat-icon"><icon-link /></div>
        </div>
        <div class="v">
          {{ metrics.total }}<small>MCP {{ services.length }} · 组件 {{ components.length }}</small>
        </div>
      </div>
      <div class="stat-card">
        <div class="k">
          已上架服务
          <div class="stat-icon"><icon-check-circle /></div>
        </div>
        <div class="v">
          {{ metrics.online }}<small>/ {{ services.length }}</small>
        </div>
      </div>
      <div class="stat-card">
        <div class="k">
          工具总数
          <div class="stat-icon"><icon-tool /></div>
        </div>
        <div class="v">{{ metrics.tools }}<small>个</small></div>
      </div>
      <div class="stat-card">
        <div class="k">
          调用量
          <div class="stat-icon"><icon-thunderbolt /></div>
        </div>
        <div class="v">{{ metrics.calls.toLocaleString() }}<small>次</small></div>
      </div>
    </div>

    <!-- 服务清单 -->
    <div class="panel">
      <div class="panel-h">
        <div class="row gap8">
          <b>服务清单</b>
          <a-radio-group v-model="source" type="button" size="small">
            <a-radio value="全部">全部</a-radio>
            <a-radio value="MCP 服务">MCP 服务</a-radio>
            <a-radio value="组件">组件</a-radio>
            <a-radio value="原子能力">原子能力</a-radio>
          </a-radio-group>
          <a-input
            v-model="keyword"
            placeholder="搜索名称 / 所属系统 / 描述"
            allow-clear
            size="small"
            class="search"
          >
            <template #prefix><icon-search /></template>
          </a-input>
        </div>
        <span class="small muted">鉴权信息脱敏展示 · 实际凭证由密钥中心托管</span>
      </div>
      <a-table
        :data="filteredServices"
        :loading="loading"
        :pagination="false"
        row-key="key"
        :scroll="{ x: 1380 }"
      >
        <template #columns>
          <a-table-column title="名称" :width="240">
            <template #cell="{ record }">
              <div class="tbl-title">{{ record.name }}</div>
              <div class="tbl-sub">{{ record.description || '暂无描述' }}</div>
            </template>
          </a-table-column>
          <a-table-column title="来源" :width="105">
            <template #cell="{ record }">
              <span class="chip" :class="sourceClass(record.source)">{{ record.source }}</span>
            </template>
          </a-table-column>
          <a-table-column title="系统 / 分类" data-index="group" :width="120" />
          <a-table-column title="传输协议" :width="120">
            <template #cell="{ record }"
              ><span class="chip">{{ record.transport }}</span></template
            >
          </a-table-column>
          <a-table-column title="鉴权" :width="90">
            <template #cell="{ record }">
              <span class="chip" :class="authClass(record.auth)">{{ record.auth }}</span>
            </template>
          </a-table-column>
          <a-table-column title="工具数" :width="80">
            <template #cell="{ record }"
              ><span class="mono">{{ record.tools }}</span></template
            >
          </a-table-column>
          <a-table-column title="状态" :width="95">
            <template #cell="{ record }">
              <span class="chip" :class="statusClass(record.status)"
                ><span class="dot"></span>{{ record.status }}</span
              >
            </template>
          </a-table-column>
          <a-table-column title="健康" :width="90">
            <template #cell="{ record }">
              <span class="chip" :class="healthClass(record.healthStatus)">
                <span class="dot"></span>{{ record.healthStatus || '未知' }}
              </span>
            </template>
          </a-table-column>
          <a-table-column title="调用量" :width="90">
            <template #cell="{ record }"
              ><span class="mono">{{ record.calls.toLocaleString() }}</span></template
            >
          </a-table-column>
          <a-table-column title="成功率" :width="85">
            <template #cell="{ record }">{{ record.successRate }}%</template>
          </a-table-column>
          <a-table-column title="操作" :width="250" fixed="right">
            <template #cell="{ record }">
              <!-- 组件与原子能力走各自的编辑页，MCP 服务在详情抽屉里管理 -->
              <template v-if="record.source === 'MCP 服务'">
                <a-button size="mini" type="primary" @click="openDetail(record.id)">管理</a-button>
                <a-button size="mini" style="margin-left: 6px" @click="checkHealth(record)"
                  >体检</a-button
                >
                <a-button
                  size="mini"
                  style="margin-left: 6px"
                  :status="record.status === '已上架' ? 'normal' : 'success'"
                  @click="toggleStatus(record)"
                >
                  {{ record.status === '已上架' ? '下架' : '上架' }}
                </a-button>
                <a-button
                  size="mini"
                  status="danger"
                  style="margin-left: 6px"
                  @click="removeService(record)"
                  >删除</a-button
                >
              </template>
              <a-button v-else size="mini" @click="goComponents">去组件管理</a-button>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <!-- 新增 / 编辑服务 -->
    <a-modal
      v-model:visible="formVisible"
      :title="editingId ? '编辑 MCP 服务' : '手动注册 MCP 服务'"
      :width="580"
      :on-before-ok="submitForm"
      :ok-text="editingId ? '保存' : '注册'"
      cancel-text="取消"
    >
      <a-form :model="form" layout="vertical">
        <a-form-item label="服务名称" required>
          <a-input v-model="form.name" placeholder="例如：合同系统服务" allow-clear />
        </a-form-item>
        <div class="grid2">
          <a-form-item label="所属系统">
            <a-select v-model="form.system">
              <a-option v-for="s in SYSTEMS" :key="s" :value="s">{{ s }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="传输协议">
            <a-select v-model="form.transport">
              <a-option v-for="t in TRANSPORTS" :key="t" :value="t">{{ t }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <div class="grid2">
          <a-form-item label="鉴权方式">
            <a-select v-model="form.auth">
              <a-option v-for="a in AUTHS" :key="a" :value="a">{{ a }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="凭证引用">
            <a-input
              v-model="form.secretRef"
              placeholder="env:OMNI_MCP_XXX，留空自动生成"
              allow-clear
            />
          </a-form-item>
        </div>
        <a-form-item label="服务端点">
          <a-input
            v-model="form.endpoint"
            placeholder="https://mcp.example.com/tools，留空使用 mock 端点"
            allow-clear
          />
        </a-form-item>
        <a-form-item label="服务说明">
          <a-textarea
            v-model="form.description"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            placeholder="说明该服务提供的能力与使用场景"
          />
        </a-form-item>
        <div class="small muted">
          {{
            editingId
              ? '修改后立即生效；凭证引用留空表示保持原值。'
              : '注册后进入「调试中」，同步或登记工具并体检后可上架；凭证仅保存引用，不落库明文。'
          }}
        </div>
      </a-form>
    </a-modal>

    <!-- 服务详情：工具清单 + 调试台 + 服务配置，一处管全 -->
    <a-drawer v-model:visible="detailVisible" :width="760" unmount-on-close :footer="false">
      <template #title>
        <div class="row gap8 wrap">
          <b>{{ current?.name }}</b>
          <span class="chip mono">{{ current?.code }}</span>
          <span class="chip" :class="statusClass(current?.status || '')">{{ current?.status }}</span>
        </div>
      </template>
      <div v-if="current">
        <div class="row gap6 mb12 wrap">
          <span class="chip">{{ current.system }}</span>
          <span class="chip">{{ current.transport }}</span>
          <span class="chip" :class="authClass(current.auth)">{{ current.auth }}</span>
          <span class="chip" :class="healthClass(current.healthStatus)">
            <span class="dot"></span>{{ current.healthStatus || '未体检' }}
          </span>
          <span class="small muted ellipsis" style="margin-left: auto">
            端点：{{ current.endpoint || 'mock 端点' }}
          </span>
        </div>

        <a-tabs v-model:active-key="detailTab" type="rounded">
          <a-tab-pane key="tools" title="工具清单">
            <div class="row gap8 mb12 wrap">
              <a-button size="small" :loading="toolsLoading" @click="refreshTools">
                <template #icon><icon-refresh /></template>刷新
              </a-button>
              <a-button size="small" :loading="syncing" @click="syncTools">
                <template #icon><icon-swap /></template>同步 tools/list
              </a-button>
              <a-button size="small" type="primary" @click="openToolCreate">
                <template #icon><icon-plus /></template>登记工具
              </a-button>
              <span class="small muted" style="margin-left: auto">
                共 {{ tools.length }} 个，启用 {{ enabledToolCount }} 个
              </span>
            </div>
            <a-spin :loading="toolsLoading" class="tool-spin">
              <div class="tool-list">
                <div v-for="tool in tools" :key="tool.id" class="tool-item">
                  <div class="row between">
                    <div class="row gap8">
                      <span class="mono tool-name">{{ tool.name }}</span>
                      <span class="chip cyan">{{ tool.method }}</span>
                      <span class="chip" :class="tool.enabled ? 'success' : ''">{{
                        tool.enabled ? '启用' : '停用'
                      }}</span>
                    </div>
                    <div class="row gap6">
                      <a-button size="mini" @click="pickTool(tool)">调试</a-button>
                      <a-button size="mini" @click="openToolEdit(tool)">编辑</a-button>
                      <a-button size="mini" status="danger" @click="removeTool(tool)">删除</a-button>
                    </div>
                  </div>
                  <div class="small muted">{{ tool.description || '未填写描述' }}</div>
                  <pre class="schema-preview">{{ prettyJson(tool.inputSchema) }}</pre>
                </div>
                <a-empty v-if="!tools.length" description="暂无工具，可同步 tools/list 或手动登记" />
              </div>
            </a-spin>
          </a-tab-pane>

          <a-tab-pane key="debug" title="调试台">
            <a-form :model="debugModel" layout="vertical">
              <a-form-item label="工具">
                <a-select v-model="invokeTool" placeholder="选择工具">
                  <a-option v-for="t in tools.filter((x) => x.enabled)" :key="t.id" :value="t.name">
                    {{ t.name }}
                  </a-option>
                </a-select>
              </a-form-item>
              <a-form-item label="参数（JSON）">
                <a-textarea v-model="invokeParams" :auto-size="{ minRows: 5, maxRows: 10 }" class="mono" />
              </a-form-item>
            </a-form>
            <div class="row gap8">
              <a-button type="primary" :loading="invoking" :disabled="!invokeTool" @click="invokeToolCall">
                <template #icon><icon-play-arrow /></template>发起调用
              </a-button>
              <span v-if="invokeResult" class="small muted">
                {{ invokeResult.ok ? '调用成功' : '调用失败' }} · {{ invokeResult.latencyMs }}ms ·
                {{ invokeResult.traceId }}
              </span>
            </div>
            <pre v-if="invokeResult" class="code-block mt12">{{
              prettyJson(invokeResult.result ?? invokeResult.error)
            }}</pre>
            <div v-else class="notice mt12">
              <icon-info-circle />
              真实调用，受限流与熔断保护；建议先用测试凭证验证返回结构。
            </div>
          </a-tab-pane>

          <a-tab-pane key="settings" title="服务配置">
            <a-descriptions :data="descRows" :column="2" bordered size="small" />
            <div class="row gap8 mt16">
              <a-button @click="openEdit(current)">编辑配置</a-button>
              <a-button :loading="healthChecking" @click="checkHealth(current)">健康体检</a-button>
              <a-button
                :status="current.status === '已上架' ? 'normal' : 'success'"
                @click="toggleStatus(current)"
              >
                {{ current.status === '已上架' ? '下架' : '上架' }}
              </a-button>
            </div>
            <div class="notice warn mt16">
              <icon-info-circle />
              上架后：智能体与工作流可引用该服务的工具。下架不影响已有编排，但新调用会被拒绝。
            </div>
          </a-tab-pane>
        </a-tabs>
      </div>
    </a-drawer>

    <!-- 登记 / 编辑工具 -->
    <a-modal
      v-model:visible="toolVisible"
      :title="editingToolId ? '编辑 MCP 工具' : '登记 MCP 工具'"
      :width="540"
      :on-before-ok="submitTool"
      :ok-text="editingToolId ? '保存' : '登记'"
      cancel-text="取消"
    >
      <a-form :model="toolForm" layout="vertical">
        <a-form-item label="工具名称" required>
          <a-input v-model="toolForm.name" placeholder="例如：query_contract" allow-clear />
        </a-form-item>
        <a-form-item label="工具描述">
          <a-input v-model="toolForm.description" placeholder="说明工具用途" allow-clear />
        </a-form-item>
        <a-form-item label="方法">
          <a-select v-model="toolForm.method">
            <a-option value="POST">POST</a-option>
            <a-option value="GET">GET</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="示例参数（JSON）">
          <a-textarea
            v-model="toolForm.sample"
            :auto-size="{ minRows: 3, maxRows: 6 }"
            class="mono"
            placeholder='{"contractId": "C-001"}'
          />
        </a-form-item>
        <div class="small muted">留空 Schema 时，系统会按示例参数自动推断入参结构。</div>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 开发者中心 / MCP 服务
 * 页面职责：MCP 服务的唯一管理入口——注册、编辑、删除、工具登记与同步、调试调用、体检、上下架。
 * 数据来源：全部走 /v1/mcp/* 真实接口，不再保留本地工具库回退，避免与服务端契约分叉。
 * 关键交互：「添加服务」下拉分流到连接器 / 仓库导入 / Server 构建器 / 手动填写；
 *           服务详情抽屉集中承载工具清单、调试台与服务配置。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconCheckCircle,
  IconDown,
  IconInfoCircle,
  IconLink,
  IconPlayArrow,
  IconPlus,
  IconRefresh,
  IconSearch,
  IconSwap,
  IconThunderbolt,
  IconTool,
} from '@arco-design/web-vue/es/icon'
import { useRoute, useRouter } from 'vue-router'
import { api } from '@/api'
import { runtime } from '@/api/runtime'
import type { McpInvokeResult, McpService, McpToolView } from '@/types'

const router = useRouter()
const route = useRoute()

const TRANSPORTS: McpService['transport'][] = ['Streamable HTTP', 'SSE', 'stdio']
const AUTHS: McpService['auth'][] = ['OAuth2', 'API Key', 'mTLS']
const SYSTEMS = ['企业微信', '会议系统', 'OA 系统', '文档系统', 'CRM 系统', '工单系统', '其他']

const services = ref<McpService[]>([])
/**
 * 组件与原子能力：与 MCP 服务同属「可被智能体引用的能力」，
 * 在清单里合并展示并统一称为 MCP 服务，用来源标签区分数据归属。
 * 数据仍由各自接口提供，不迁移到 MCP 服务表，避免丢失 category / engine 等专属字段。
 */
const components = ref<CapabilityRow[]>([])
const loading = ref(true)
const keyword = ref('')
const source = ref<SourceFilter>('全部')

/** 清单行：MCP 服务与组件统一成同一套列 */
type SourceKind = 'MCP 服务' | '组件' | '原子能力'
type SourceFilter = '全部' | SourceKind

interface CapabilityRow {
  /** 表格 row-key，前缀区分不同来源的 id */
  key: string
  id: string
  source: SourceKind
  name: string
  /** MCP 服务为所属系统，组件为分类 */
  group: string
  transport: string
  auth: string
  tools: number
  status: string
  healthStatus?: McpService['healthStatus']
  calls: number
  successRate: number
  owner: string
  description: string
}

/** 把 MCP 服务映射为清单行 */
function serviceRow(s: McpService): CapabilityRow {
  return {
    key: s.id,
    id: s.id,
    source: 'MCP 服务',
    name: s.name,
    group: s.system,
    transport: s.transport,
    auth: s.auth,
    tools: s.tools,
    status: s.status,
    healthStatus: s.healthStatus,
    calls: s.calls,
    successRate: s.successRate,
    owner: s.owner,
    description: s.description || '',
  }
}

/** 三类来源合并后的完整清单 */
const rows = computed<CapabilityRow[]>(() => [
  ...services.value.map(serviceRow),
  ...components.value,
])

/** 清单检索：名称、所属系统/分类、服务码三处命中任一即可 */
const filteredServices = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return rows.value.filter((r) => {
    if (source.value !== '全部' && r.source !== source.value) return false
    if (!kw) return true
    return (
      r.name.toLowerCase().includes(kw) ||
      r.group.toLowerCase().includes(kw) ||
      r.description.toLowerCase().includes(kw)
    )
  })
})

const metrics = computed(() => {
  const online = services.value.filter((s) => s.status === '已上架').length
  const tools = services.value.reduce((sum, s) => sum + s.tools, 0)
  const calls = services.value.reduce((sum, s) => sum + s.calls, 0)
  const avgSuccess = services.value.length
    ? services.value.reduce((sum, s) => sum + s.successRate, 0) / services.value.length
    : 0
  return {
    online,
    tools,
    calls,
    avgSuccess: avgSuccess.toFixed(1),
    total: services.value.length + components.value.length,
  }
})

/** 来源标签配色：MCP 服务为主色，组件与原子能力用中性色区分 */
function sourceClass(s: SourceKind): string {
  return s === 'MCP 服务' ? 'primary' : s === '组件' ? 'cyan' : 'purple'
}


function statusClass(s: string): string {
  return s === '已上架' ? 'success' : s === '调试中' ? 'warning' : ''
}
function authClass(a?: McpService['auth']): string {
  return a === 'OAuth2' ? 'primary' : a === 'mTLS' ? 'purple' : 'cyan'
}
function healthClass(status?: McpService['healthStatus']): string {
  return status === '健康' ? 'success' : status === '异常' ? 'danger' : ''
}
function prettyJson(value: unknown): string {
  if (value === undefined || value === null || value === '') return '{}'
  if (typeof value === 'string') {
    try {
      return JSON.stringify(JSON.parse(value), null, 2)
    } catch {
      return value
    }
  }
  try {
    return JSON.stringify(value, null, 2)
  } catch {
    return String(value)
  }
}

async function loadAll() {
  loading.value = true
  try {
    // 三类能力并发拉取；组件侧失败不阻塞服务清单，避免一个接口异常导致整页空白
    const [list, comps, atoms] = await Promise.all([
      runtime.listMcpServices(),
      api.listComponents().catch(() => []),
      api.listAtoms().catch(() => []),
    ])
    services.value = list
    components.value = [
      ...comps.map((c) => ({
        key: `c-${c.id}`,
        id: c.id,
        source: '组件' as const,
        name: c.name,
        group: c.category,
        transport: '—',
        auth: '—',
        tools: 1,
        status: c.status,
        calls: c.calls,
        successRate: c.successRate,
        owner: '—',
        description: c.description,
      })),
      ...atoms.map((a) => ({
        key: `a-${a.id}`,
        id: a.id,
        source: '原子能力' as const,
        name: a.name,
        group: a.category,
        transport: '—',
        auth: '—',
        tools: 1,
        status: a.status,
        calls: a.calls,
        successRate: a.successRate,
        owner: a.engine,
        description: a.description,
      })),
    ]
  } catch (e) {
    Message.error((e as Error).message || 'MCP 服务清单加载失败')
  } finally {
    loading.value = false
  }
}

/* ---------------- 添加服务：四条来源汇入同一份服务台账 ---------------- */
/** 添加入口分流：连接器 / 仓库导入 / 构建器 / 手动填写 */
function onAddSelect(value: string | number | Record<string, unknown> | undefined) {
  const key = String(value)
  if (key === 'market') {
    router.push('/developer/connectors')
    return
  }
  if (key === 'import') {
    router.push('/developer/mcp-import')
    return
  }
  if (key === 'skill') {
    router.push('/developer/skill-import')
    return
  }
  if (key === 'builder') {
    router.push('/developer/mcp-builder')
    return
  }
  openCreate()
}

/** 组件行跳转到组件管理页做精细化编辑（组件详情不在本页抽屉内展开） */
function goComponents() {
  router.push('/developer/components')
}

/* ---------------- 新增 / 编辑服务 ---------------- */
const formVisible = ref(false)
const editingId = ref('')
const form = reactive({
  name: '',
  system: '其他',
  transport: 'Streamable HTTP' as McpService['transport'],
  auth: 'API Key' as McpService['auth'],
  endpoint: '',
  secretRef: '',
  description: '',
})

function resetForm() {
  Object.assign(form, {
    name: '',
    system: '其他',
    transport: 'Streamable HTTP',
    auth: 'API Key',
    endpoint: '',
    secretRef: '',
    description: '',
  })
}

function openCreate() {
  editingId.value = ''
  resetForm()
  formVisible.value = true
}

/** 编辑：凭证引用不回显，留空即保持原值 */
function openEdit(service: McpService) {
  editingId.value = service.id
  Object.assign(form, {
    name: service.name,
    system: service.system,
    transport: service.transport,
    auth: service.auth,
    endpoint: service.endpoint || '',
    secretRef: '',
    description: service.description || '',
  })
  formVisible.value = true
}

async function submitForm(): Promise<boolean> {
  const name = form.name.trim()
  if (!name) {
    Message.warning('请填写服务名称')
    return false
  }
  const payload = {
    name,
    system: form.system,
    transport: form.transport,
    auth: form.auth,
    endpoint: form.endpoint.trim(),
    description: form.description.trim(),
  }
  const secretRef = form.secretRef.trim()
  try {
    if (editingId.value) {
      await runtime.updateMcpService(editingId.value, secretRef ? { ...payload, secretRef } : payload)
      Message.success('服务配置已更新')
    } else {
      const created = await runtime.registerMcpService({
        ...payload,
        endpoint: payload.endpoint || undefined,
        description: payload.description || undefined,
        secretRef: secretRef || undefined,
      })
      Message.success(`服务「${name}」已注册，当前为「调试中」，可同步工具后体检上架`)
      await loadAll()
      formVisible.value = false
      onDetailOpened(created.id)
      return true
    }
    await loadAll()
    if (current.value) refreshCurrent()
    return true
  } catch (e) {
    Message.error((e as Error).message || (editingId.value ? '保存失败' : '注册失败'))
    return false
  }
}

async function toggleStatus(record: McpService) {
  const next: McpService['status'] = record.status === '已上架' ? '已下架' : '已上架'
  try {
    await runtime.updateMcpServiceStatus(record.id, next)
    Message.success(next === '已上架' ? '服务已上架' : '服务已下架')
    await loadAll()
    refreshCurrent()
  } catch (e) {
    Message.error((e as Error).message || '状态变更失败')
  }
}

const healthChecking = ref(false)
async function checkHealth(record: McpService) {
  healthChecking.value = true
  try {
    const result = await runtime.checkMcpHealth(record.id)
    if (result.ok) Message.success(`${record.name}：${result.message}（${result.latencyMs} ms）`)
    else Message.warning(`${record.name}：${result.message}`)
    await loadAll()
    refreshCurrent()
  } catch (e) {
    Message.error((e as Error).message || '体检失败')
  } finally {
    healthChecking.value = false
  }
}

function removeService(record: McpService) {
  Modal.confirm({
    title: '删除 MCP 服务',
    content: `确认删除「${record.name}」及其工具定义？已上架服务需先下架。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        await runtime.deleteMcpService(record.id)
        Message.success('服务已删除')
        if (current.value?.id === record.id) detailVisible.value = false
        await loadAll()
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    },
  })
}

/* ---------------- 服务详情（工具 / 调试 / 配置） ---------------- */
const detailVisible = ref(false)
const detailTab = ref<string | number>('tools')
const current = ref<McpService | null>(null)
const tools = ref<McpToolView[]>([])
const toolsLoading = ref(false)
const syncing = ref(false)
const invokeTool = ref('')
const invokeParams = ref('{}')
const debugModel: Record<string, unknown> = {}
const invoking = ref(false)
const invokeResult = ref<McpInvokeResult | null>(null)

const enabledToolCount = computed(() => tools.value.filter((t) => t.enabled).length)

const descRows = computed(() => {
  const s = current.value
  if (!s) return []
  return [
    { label: '所属系统', value: s.system },
    { label: '传输协议', value: s.transport },
    { label: '鉴权方式', value: s.auth },
    { label: '负责人', value: s.owner },
    { label: '服务码', value: s.code },
    { label: '服务端点', value: s.endpoint || 'mock 端点' },
    { label: '工具数量', value: `${s.tools} 个` },
    { label: 'P95 延迟', value: `${s.p95} ms` },
    { label: '调用量', value: `${s.calls.toLocaleString()} 次` },
    { label: '成功率', value: `${s.successRate}%` },
    {
      label: '健康状态',
      value: `${s.healthStatus || '未知'}${s.healthLatency ? ` · ${s.healthLatency} ms` : ''}`,
    },
    { label: '最近体检', value: s.lastHealthAt || '暂无记录' },
  ]
})

/** 从清单里取最新的服务对象，避免详情抽屉展示过期状态 */
function refreshCurrent() {
  if (!current.value) return
  current.value = services.value.find((s) => s.id === current.value?.id) ?? current.value
}

async function refreshTools() {
  if (!current.value) return
  toolsLoading.value = true
  try {
    tools.value = await runtime.listMcpTools(current.value.id)
    if (!tools.value.some((t) => t.name === invokeTool.value)) {
      const first = tools.value.find((t) => t.enabled)
      invokeTool.value = first?.name || ''
      invokeParams.value = JSON.stringify(first?.sample || {}, null, 2)
    }
  } catch (e) {
    Message.error((e as Error).message || '加载工具失败')
  } finally {
    toolsLoading.value = false
  }
}

/** 打开服务详情；tab 决定落在工具清单还是调试台 */
async function openDetail(id: string, tab: 'tools' | 'debug' | 'settings' = 'tools') {
  await onDetailOpened(id, tab)
}

/** 打开详情并加载工具，供新增成功和跨页跳转复用 */
async function onDetailOpened(id: string, tab: 'tools' | 'debug' | 'settings' = 'tools') {
  const found = services.value.find((s) => s.id === id)
  if (!found) {
    // 可能是刚注册的服务，清单还没刷新
    await loadAll()
  }
  const target = services.value.find((s) => s.id === id)
  if (!target) {
    Message.warning('未找到该服务，可能已被删除')
    return
  }
  current.value = target
  detailTab.value = tab
  invokeResult.value = null
  tools.value = []
  detailVisible.value = true
  await refreshTools()
}

async function syncTools() {
  if (!current.value) return
  syncing.value = true
  try {
    tools.value = await runtime.syncMcpTools(current.value.id)
    Message.success(`已同步 ${tools.value.length} 个工具`)
    await loadAll()
    refreshCurrent()
  } catch (e) {
    Message.error((e as Error).message || '同步失败')
  } finally {
    syncing.value = false
  }
}

function pickTool(tool: McpToolView) {
  detailTab.value = 'debug'
  invokeTool.value = tool.name
  invokeParams.value = JSON.stringify(tool.sample || {}, null, 2)
  invokeResult.value = null
}

async function invokeToolCall() {
  if (!current.value || !invokeTool.value) return
  let params: Record<string, unknown>
  try {
    params = invokeParams.value.trim() ? JSON.parse(invokeParams.value) : {}
  } catch {
    Message.warning('参数不是合法 JSON')
    return
  }
  invoking.value = true
  invokeResult.value = null
  try {
    invokeResult.value = await runtime.invokeMcpTool(current.value.id, invokeTool.value, params)
    Message.success(`调用成功 · ${invokeResult.value.latencyMs}ms`)
    await loadAll()
    refreshCurrent()
  } catch (e) {
    Message.error((e as Error).message || '调用失败')
  } finally {
    invoking.value = false
  }
}

/* ---------------- 工具登记 / 编辑 / 删除 ---------------- */
const toolVisible = ref(false)
const editingToolId = ref('')
const toolForm = reactive({ name: '', description: '', method: 'POST', sample: '{\n  \n}' })

function openToolCreate() {
  editingToolId.value = ''
  Object.assign(toolForm, { name: '', description: '', method: 'POST', sample: '{\n  \n}' })
  toolVisible.value = true
}

function openToolEdit(tool: McpToolView) {
  editingToolId.value = tool.id
  Object.assign(toolForm, {
    name: tool.name,
    description: tool.description || '',
    method: tool.method || 'POST',
    sample: JSON.stringify(tool.sample || {}, null, 2),
  })
  toolVisible.value = true
}

async function submitTool(): Promise<boolean> {
  if (!current.value) return false
  const name = toolForm.name.trim()
  if (!name) {
    Message.warning('请填写工具名称')
    return false
  }
  const payload = {
    name,
    description: toolForm.description.trim(),
    method: toolForm.method,
    sample: toolForm.sample.trim() || '{}',
  }
  try {
    if (editingToolId.value) {
      await runtime.updateMcpTool(current.value.id, editingToolId.value, payload)
      Message.success('工具已更新')
    } else {
      await runtime.addMcpTool(current.value.id, payload)
      Message.success('工具已登记')
    }
    toolVisible.value = false
    await refreshTools()
    await loadAll()
    refreshCurrent()
    return true
  } catch (e) {
    Message.error((e as Error).message || (editingToolId.value ? '更新失败' : '登记失败'))
    return false
  }
}

function removeTool(tool: McpToolView) {
  if (!current.value) return
  Modal.confirm({
    title: '删除工具',
    content: `确认删除工具「${tool.name}」？引用该工具的工作流需要同步调整。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        tools.value = await runtime.deleteMcpTool(current.value!.id, tool.id)
        Message.success('工具已删除')
        await loadAll()
        refreshCurrent()
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    },
  })
}

onMounted(async () => {
  await loadAll()
  // 从工具导入 / 构建器跳转过来时带 serviceId，直接打开该服务详情
  const targetId = typeof route.query.serviceId === 'string' ? route.query.serviceId : ''
  if (targetId) {
    await onDetailOpened(targetId)
  }
})
</script>

<style scoped>
.ml4 {
  margin-left: 4px;
}
.mt6 {
  margin-top: 6px;
}
.search {
  width: 220px;
}
.dd-desc {
  font-size: 11.5px;
  color: var(--ink-3);
  line-height: 1.5;
}
.grid2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 12px;
}
.tool-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.tool-spin {
  width: 100%;
}
.tool-item {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 12px;
}
.tool-name {
  font-size: 12.5px;
  font-weight: 600;
}
.tool-item .small.muted {
  margin-top: 4px;
  line-height: 1.6;
}
.schema-preview {
  margin: 6px 0 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--bg-2);
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
  font-size: 11px;
  line-height: 1.6;
  color: var(--ink-2);
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 160px;
  overflow: auto;
}
.code-block {
  margin: 0;
  padding: 12px 14px;
  border-radius: 8px;
  background: var(--fill-1);
  border: 1px solid var(--line-2);
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--ink-2);
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 300px;
  overflow: auto;
}
</style>
