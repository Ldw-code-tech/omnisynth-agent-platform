<template>
  <div class="mcp">
    <div class="page-head">
      <div>
        <h1>MCP 服务网关</h1>
      </div>
      <div class="acts">
        <a-button type="primary" @click="openRegister">
          <template #icon><icon-plus /></template>注册服务
        </a-button>
      </div>
    </div>

    <!-- 指标卡：网关规模与调用健康度 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">
          已上架服务
          <div class="stat-icon"><icon-link /></div>
        </div>
        <div class="v">
          {{ metrics.online }}<small>/ {{ services.length }}</small>
        </div>
        <div class="d">覆盖企业微信、会议、OA、文档、CRM</div>
      </div>
      <div class="stat-card">
        <div class="k">
          工具总数
          <div class="stat-icon"><icon-tool /></div>
        </div>
        <div class="v">{{ metrics.tools }}<small>个</small></div>
        <div class="d">按需授权给智能体调用</div>
      </div>
      <div class="stat-card">
        <div class="k">
          调用量
          <div class="stat-icon"><icon-thunderbolt /></div>
        </div>
        <div class="v">{{ metrics.calls.toLocaleString() }}<small>次</small></div>
        <div class="d">近 30 日网关转发累计</div>
      </div>
      <div class="stat-card">
        <div class="k">
          平均成功率
          <div class="stat-icon"><icon-check-circle /></div>
        </div>
        <div class="v">{{ metrics.avgSuccess }}<small>%</small></div>
        <div class="d">失败请求自动重试并留痕</div>
      </div>
    </div>

    <!-- 服务清单：鉴权信息脱敏展示，操作列按需打开工具清单或调试台 -->
    <div class="panel">
      <div class="panel-h">
        <b>服务清单</b>
        <span class="small muted">鉴权信息脱敏展示 · 实际凭证由密钥中心托管</span>
      </div>
      <a-table
        :data="services"
        :loading="loading"
        :pagination="false"
        row-key="id"
        :scroll="{ x: 1280 }"
      >
        <template #columns>
          <a-table-column title="服务名" :width="210">
            <template #cell="{ record }">
              <div class="tbl-title">{{ record.name }}</div>
              <div class="tbl-sub">负责人 {{ record.owner }}</div>
            </template>
          </a-table-column>
          <a-table-column title="系统" data-index="system" :width="110" />
          <a-table-column title="传输协议" :width="140">
            <template #cell="{ record }"
              ><span class="chip">{{ record.transport }}</span></template
            >
          </a-table-column>
          <a-table-column title="鉴权" :width="100">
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
          <a-table-column title="健康" :width="95">
            <template #cell="{ record }">
              <span class="chip" :class="healthClass(record.healthStatus)">
                <span class="dot"></span>{{ record.healthStatus || '未知' }}
              </span>
            </template>
          </a-table-column>
          <a-table-column title="调用量" :width="100">
            <template #cell="{ record }"
              ><span class="mono">{{ record.calls.toLocaleString() }}</span></template
            >
          </a-table-column>
          <a-table-column title="成功率" :width="90">
            <template #cell="{ record }">{{ record.successRate }}%</template>
          </a-table-column>
          <a-table-column title="P95" :width="80">
            <template #cell="{ record }"
              ><span class="mono">{{ record.p95 }} ms</span></template
            >
          </a-table-column>
          <a-table-column title="操作" :width="260" fixed="right">
            <template #cell="{ record }">
              <a-link @click="openDrawer(record.id, 'debug')">调试台</a-link>
              <a-divider direction="vertical" />
              <a-link @click="checkHealth(record)">体检</a-link>
              <a-divider direction="vertical" />
              <a-link @click="openDrawer(record.id, 'tools')">工具清单</a-link>
              <a-divider direction="vertical" />
              <a-link :status="record.status === '已上架' ? 'danger' : undefined" @click="toggleStatus(record)">
                {{ record.status === '已上架' ? '下架' : '上架' }}
              </a-link>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <!-- 服务注册：一期只做本地提示，不写入 Mock 库，避免污染演示数据 -->
    <a-modal
      v-model:visible="registerVisible"
      title="注册 MCP 服务"
      :width="540"
      ok-text="提交注册"
      @ok="submitRegister"
    >
      <a-form :model="registerForm" layout="vertical">
        <a-form-item label="服务名称" required>
          <a-input v-model="registerForm.name" placeholder="例如：合同系统服务" allow-clear />
        </a-form-item>
        <div class="grid2">
          <a-form-item label="所属系统">
            <a-select v-model="registerForm.system">
              <a-option v-for="s in SYSTEMS" :key="s" :value="s">{{ s }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="传输协议">
            <a-select v-model="registerForm.transport">
              <a-option v-for="t in TRANSPORTS" :key="t" :value="t">{{ t }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="鉴权方式">
          <a-select v-model="registerForm.auth">
            <a-option v-for="a in AUTHS" :key="a" :value="a">{{ a }}</a-option>
          </a-select>
        </a-form-item>
        <div class="notice warn">
          <icon-info-circle />
          注册后需通过安全评审与连通性测试，凭证由密钥中心统一托管，页面不保存明文密钥。
        </div>
      </a-form>
    </a-modal>

    <!-- 调试台 / 工具清单：查看工具定义并模拟 JSON-RPC 请求响应 -->
    <a-drawer v-model:visible="drawerVisible" :width="540" :footer="false">
      <template #title>
        <span
          >MCP 服务<span class="muted small"> · {{ current?.name || '' }}</span></span
        >
      </template>
      <div v-if="current">
        <div class="row gap6 wrap mb12">
          <span class="chip" :class="statusClass(current.status)">{{ current.status }}</span>
          <span class="chip">{{ current.transport }}</span>
          <span class="chip" :class="authClass(current.auth)">{{ current.auth }}</span>
          <span class="chip">{{ current.system }}</span>
        </div>
        <a-descriptions :data="descRows" :column="2" bordered size="small" />

        <!-- 抽屉页签：工具清单用于确认契约，调试台用于查看 JSON-RPC 请求/响应并模拟调用 -->
        <a-tabs v-model:active-key="drawerTab" type="rounded" class="mt16">
          <!-- 工具清单：按服务所属系统映射静态工具定义，含方法、说明与示例参数 -->
          <a-tab-pane key="tools" title="工具清单">
            <div class="tool-list">
              <div v-if="!toolList.length" class="small muted">
                暂无工具，请等待服务端同步或检查服务状态
              </div>
              <div v-for="t in toolList" :key="t.name" class="tool-item">
                <div class="row between gap8">
                  <b class="mono">{{ t.name }}</b>
                  <span class="chip" :class="t.method === 'GET' ? 'primary' : 'success'">{{
                    t.method
                  }}</span>
                </div>
                <p>{{ t.desc }}</p>
              </div>
            </div>
          </a-tab-pane>

          <!-- 调试台：展示 tools/call 请求示例，点击后生成模拟响应与耗时，不发起真实网关调用 -->
          <a-tab-pane key="debug" title="调试台">
            <div class="row between mb8">
              <b class="small">请求（JSON-RPC 2.0）</b>
              <span class="small muted">tools/call</span>
            </div>
            <pre class="code-block">{{ requestExample }}</pre>
            <div class="row between mt12 mb8">
              <b class="small">响应</b>
              <span v-if="debugCost" class="chip success">耗时 {{ debugCost }} ms</span>
            </div>
            <pre class="code-block">{{ debugResponse }}</pre>
            <a-button class="mt12" type="primary" long :loading="debugging" @click="runDebug">
              <template #icon><icon-play-arrow /></template>发送调试请求
            </a-button>
          </a-tab-pane>
        </a-tabs>
      </div>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / MCP 服务网关
 * 页面职责：统一纳管企业系统能力，展示服务所属系统、传输协议、鉴权方式、工具数量与调用健康度，
 *           并提供工具清单与 JSON-RPC 调试入口。
 * 用户场景：平台管理员盘点已接入服务与调用表现；开发者确认可用工具并查看请求/响应结构。
 * 数据来源：后端可用时走 runtime.listMcpServices / listMcpTools / invokeMcpTool 真实接口；
 *           后端不可用时回退 api.listMcp() 的本地 Mock 数据。
 * 关键交互：调试台（真实 tools/call 调用）、工具清单、注册服务、服务上下架。
 * 二期边界（P2-C）：真实工具调用由 MCP 网关完成，HTTP 传输支持真实端点与 mock:// 演示端点；
 *           stdio / SSE 传输明确返回「待接入」；调用包含限流、熔断、统计与审计留痕。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import {
  IconCheckCircle,
  IconInfoCircle,
  IconLink,
  IconPlayArrow,
  IconPlus,
  IconThunderbolt,
  IconTool,
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import { runtime, runtimeAvailable } from '@/api/runtime'
import type { McpService, McpToolView } from '@/types'

interface McpTool {
  name: string
  method: 'GET' | 'POST'
  desc: string
  sample: Record<string, unknown>
}

// 传输协议与鉴权方式枚举与 MCP 网关注册规范保持一致，注册表单只允许选择受支持的值
const TRANSPORTS: McpService['transport'][] = ['Streamable HTTP', 'SSE', 'stdio']
const AUTHS: McpService['auth'][] = ['OAuth2', 'API Key', 'mTLS']
// 系统枚举决定工具库映射：新系统未配置工具时会回退到 tools/list、tools/call 默认工具
const SYSTEMS = ['企业微信', '会议系统', 'OA 系统', '文档系统', 'CRM 系统', '工单系统', '其他']

// MCP 服务全量清单：指标卡与表格共用该数据
const services = ref<McpService[]>([])
// 表格加载标记，首次请求完成前展示占位
const loading = ref(true)
// 是否为后端真实模式：true 时台账/工具/调试均走后端，false 回退一期 Mock
const serverMode = ref(false)
// 后端返回的真实工具清单：打开抽屉时按服务加载
const runtimeTools = ref<McpToolView[]>([])

/** 头部指标：已上架服务数、工具总数、近 30 日调用量与平均成功率 */
const metrics = computed(() => {
  const online = services.value.filter((s) => s.status === '已上架').length
  const tools = services.value.reduce((sum, s) => sum + s.tools, 0)
  const calls = services.value.reduce((sum, s) => sum + s.calls, 0)
  const avgSuccess = services.value.length
    ? services.value.reduce((sum, s) => sum + s.successRate, 0) / services.value.length
    : 0
  return { online, tools, calls, avgSuccess: avgSuccess.toFixed(1) }
})

/** 服务状态配色：已上架可直接使用，调试中提示尚未完成连通性验证 */
function statusClass(s: McpService['status']): string {
  return s === '已上架' ? 'success' : s === '调试中' ? 'warning' : ''
}

/** 鉴权方式配色：OAuth2 主色、mTLS 紫色、API Key 青色，仅用于视觉区分 */
function authClass(a: McpService['auth']): string {
  return a === 'OAuth2' ? 'primary' : a === 'mTLS' ? 'purple' : 'cyan'
}

/** 健康状态配色：健康绿色、异常红色、未体检保持中性 */
function healthClass(status?: McpService['healthStatus']): string {
  return status === '健康' ? 'success' : status === '异常' ? 'danger' : ''
}

/** 手动体检：调用网关健康检查接口，并把结果回填到当前行 */
async function checkHealth(record: McpService) {
  if (!serverMode.value) {
    Message.warning('演示环境不支持体检，请连接后端服务后操作')
    return
  }
  try {
    const res = await runtime.checkMcpHealth(record.id)
    record.healthStatus = res.status
    record.lastHealthAt = res.checkedAt
    record.healthLatency = res.latencyMs
    if (res.ok) {
      Message.success(`「${record.name}」健康检查通过（${res.latencyMs} ms）`)
    } else {
      Message.error(`「${record.name}」健康检查异常：${res.message}`)
    }
  } catch (e) {
    Message.error((e as Error).message || '健康检查失败')
  }
}

/* ---------------- 工具库（按系统映射） ---------------- */
/**
 * 各企业系统的工具定义映射：一期用于展示"该服务能提供哪些工具"以及调试示例，
 * 不包含真实接口地址与凭证；二期由 MCP 网关 tools/list 动态返回替换本常量。
 */
const TOOL_LIBRARY: Record<string, McpTool[]> = {
  企业微信: [
    {
      name: 'send_text_message',
      method: 'POST',
      desc: '向指定成员或群聊发送文本消息',
      sample: { to_user: 'wangzhuren', content: '会议提醒' },
    },
    {
      name: 'send_card_message',
      method: 'POST',
      desc: '发送交互式消息卡片并收集回执',
      sample: { to_user: 'wangzhuren', card_id: 'meeting_invite' },
    },
    {
      name: 'get_user_info',
      method: 'GET',
      desc: '查询通讯录成员基础信息',
      sample: { user_id: 'wangzhuren' },
    },
    {
      name: 'create_group_chat',
      method: 'POST',
      desc: '创建群聊并邀请成员',
      sample: { name: '会议保障群', members: ['zhangmin', 'chenjin'] },
    },
    {
      name: 'upload_file',
      method: 'POST',
      desc: '上传文件到会话或微盘',
      sample: { file_path: '/tmp/minutes.pdf' },
    },
  ],
  会议系统: [
    {
      name: 'create_meeting',
      method: 'POST',
      desc: '创建会议室预约与会议日程',
      sample: { title: '周例会', start: '2026-12-05 09:30', room: 'A301' },
    },
    {
      name: 'cancel_meeting',
      method: 'POST',
      desc: '取消会议并通知参会人',
      sample: { meeting_id: 'MT-20261205-01' },
    },
    {
      name: 'query_room',
      method: 'GET',
      desc: '查询会议室空闲状态',
      sample: { date: '2026-12-05', capacity: 10 },
    },
    {
      name: 'invite_participants',
      method: 'POST',
      desc: '邀请参会人并发送回执',
      sample: { meeting_id: 'MT-20261205-01', users: ['lisi', 'zhaoliu'] },
    },
    {
      name: 'get_minutes',
      method: 'GET',
      desc: '获取会议纪要或转写文本',
      sample: { meeting_id: 'MT-20261205-01' },
    },
  ],
  'OA 系统': [
    {
      name: 'create_approval',
      method: 'POST',
      desc: '发起审批单并指定审批流',
      sample: { type: '用印申请', amount: 0 },
    },
    {
      name: 'query_todo',
      method: 'GET',
      desc: '查询当前用户待办列表',
      sample: { status: 'pending' },
    },
    {
      name: 'approve_task',
      method: 'POST',
      desc: '审批通过指定任务',
      sample: { task_id: 'OA-1024', opinion: '同意' },
    },
    {
      name: 'reject_task',
      method: 'POST',
      desc: '驳回指定任务并填写原因',
      sample: { task_id: 'OA-1024', reason: '材料不完整' },
    },
    {
      name: 'query_flow',
      method: 'GET',
      desc: '查询审批流节点与流转记录',
      sample: { instance_id: 'OA-INS-88' },
    },
  ],
  文档系统: [
    {
      name: 'search_docs',
      method: 'GET',
      desc: '按关键词检索文档与知识库',
      sample: { keyword: '会议制度', top_k: 5 },
    },
    {
      name: 'read_doc',
      method: 'GET',
      desc: '读取文档正文与元数据',
      sample: { doc_id: 'DOC-2026-118' },
    },
    {
      name: 'create_doc',
      method: 'POST',
      desc: '在指定目录创建文档',
      sample: { space: '会议管理', title: '周会纪要' },
    },
    {
      name: 'update_doc',
      method: 'POST',
      desc: '追加或覆盖文档内容',
      sample: { doc_id: 'DOC-2026-118', mode: 'append' },
    },
    {
      name: 'export_pdf',
      method: 'POST',
      desc: '将文档导出为 PDF',
      sample: { doc_id: 'DOC-2026-118' },
    },
  ],
  'CRM 系统': [
    {
      name: 'search_customer',
      method: 'GET',
      desc: '按名称或统一信用代码检索客户',
      sample: { keyword: '华东制造' },
    },
    {
      name: 'get_customer',
      method: 'GET',
      desc: '获取客户画像与联系人',
      sample: { customer_id: 'C-88231' },
    },
    {
      name: 'create_followup',
      method: 'POST',
      desc: '新增客户跟进记录',
      sample: { customer_id: 'C-88231', summary: '已完成方案沟通' },
    },
    {
      name: 'list_opportunities',
      method: 'GET',
      desc: '查询销售机会与阶段',
      sample: { owner: 'zhoujie' },
    },
    {
      name: 'update_stage',
      method: 'POST',
      desc: '推进商机阶段',
      sample: { opportunity_id: 'OPP-2210', stage: '方案确认' },
    },
  ],
  工单系统: [
    {
      name: 'create_ticket',
      method: 'POST',
      desc: '创建工单并设置优先级',
      sample: { title: '会议设备故障', priority: '高' },
    },
    {
      name: 'assign_ticket',
      method: 'POST',
      desc: '将工单派给处理人',
      sample: { ticket_id: 'TK-7781', assignee: 'chenjin' },
    },
    {
      name: 'query_ticket',
      method: 'GET',
      desc: '查询工单详情与处理进度',
      sample: { ticket_id: 'TK-7781' },
    },
    {
      name: 'close_ticket',
      method: 'POST',
      desc: '关闭工单并填写处理结果',
      sample: { ticket_id: 'TK-7781', result: '已恢复' },
    },
    {
      name: 'list_my_tickets',
      method: 'GET',
      desc: '查询我的待处理工单',
      sample: { status: 'open' },
    },
  ],
}

// 兜底工具：未匹配到具体系统时，至少展示 MCP 协议层的工具发现与调用能力
const DEFAULT_TOOLS: McpTool[] = [
  { name: 'tools/list', method: 'GET', desc: '列出服务提供的工具定义', sample: {} },
  {
    name: 'tools/call',
    method: 'POST',
    desc: '调用指定工具并返回执行结果',
    sample: { name: 'example_tool', arguments: {} },
  },
]

/* ---------------- 调试台 / 工具清单 ---------------- */
// 服务详情抽屉可见性
const drawerVisible = ref(false)
// 打开抽屉时的默认页签：从「工具清单」进入便于先确认契约，再切到调试台
const drawerTab = ref<string | number>('tools')
// 当前查看的 MCP 服务；null 时抽屉内容不渲染，防止切换服务时闪现旧服务信息
const current = ref<McpService | null>(null)
// 调试请求进行中标记：控制按钮 loading
const debugging = ref(false)
// 最近一次模拟调用耗时；为 0 时响应头部不显示耗时标签
const debugCost = ref(0)
// 格式化后的 JSON-RPC 响应文本
const debugResponse = ref('')

/** 根据服务所属系统取工具定义；后端模式优先使用网关返回的工具清单 */
const toolList = computed<McpTool[]>(() => {
  if (serverMode.value) {
    return runtimeTools.value.map((t) => ({
      name: t.name,
      method: t.method === 'GET' ? 'GET' : 'POST',
      desc: t.description,
      sample: t.sample,
    }))
  }
  const system = current.value?.system ?? ''
  return TOOL_LIBRARY[system] ?? DEFAULT_TOOLS
})

// 抽屉顶部描述项：把服务的关键治理属性（协议、鉴权、负责人、SLA）整理成标签/值结构
const descRows = computed(() => {
  const s = current.value
  if (!s) return []
  return [
    { label: '所属系统', value: s.system },
    { label: '传输协议', value: s.transport },
    { label: '鉴权方式', value: s.auth },
    { label: '负责人', value: s.owner },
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

// 请求示例：固定 JSON-RPC 2.0 信封，params 取该服务第一个工具的名称与示例参数
const requestExample = computed(() => {
  const tool = toolList.value[0]
  return JSON.stringify(
    {
      jsonrpc: '2.0',
      id: 1,
      method: 'tools/call',
      params: {
        name: tool?.name ?? 'tools/list',
        arguments: tool?.sample ?? {},
      },
    },
    null,
    2,
  )
})

/** 重置调试响应：在未发送请求前展示"已连接、等待调用"的占位响应 */
function resetResponse() {
  const name = current.value?.name ?? 'MCP 服务'
  debugResponse.value = JSON.stringify(
    {
      jsonrpc: '2.0',
      id: 1,
      result: {
        content: [{ type: 'text', text: `${name} 已连接，等待调用` }],
        isError: false,
      },
    },
    null,
    2,
  )
}

/** 打开服务抽屉：按入口定位页签，并重置耗时与响应占位，避免残留上一次调试结果 */
async function openDrawer(id: string, tab: 'tools' | 'debug') {
  current.value = services.value.find((s) => s.id === id) ?? null
  drawerTab.value = tab
  debugCost.value = 0
  runtimeTools.value = []
  resetResponse()
  drawerVisible.value = true
  // 后端模式：加载网关真实工具清单，用于展示契约与调试默认参数
  if (serverMode.value && current.value) {
    try {
      runtimeTools.value = await runtime.listMcpTools(current.value.id)
    } catch (e) {
      Message.error((e as Error).message || '工具清单加载失败')
    }
  }
}

/**
 * 调试入参归一化：后端 InvokeRequest.params 是 Map（普通对象），
 * tool.sample 若不是普通对象（字符串/数组/空等），包一层 { value: sample } 或置空对象并提示，避免 400
 */
function normalizeInvokeParams(sample: unknown): Record<string, unknown> {
  if (sample && typeof sample === 'object' && !Array.isArray(sample)) {
    return sample as Record<string, unknown>
  }
  if (sample === undefined || sample === null || sample === '') {
    Message.info('示例参数为空，已按空参数发起调用')
    return {}
  }
  Message.info('示例参数不是对象，已包装为 { value: ... } 后调用')
  return { value: sample }
}

/** 发送调试请求：后端模式真实调用网关，Mock 模式返回模拟 JSON-RPC 响应 */
async function runDebug() {
  const service = current.value
  if (!service) return
  const tool = toolList.value[0]
  if (!tool) {
    Message.warning('该服务暂无可用工具')
    return
  }
  debugging.value = true
  // 后端模式：经 MCP 网关调用工具，返回真实 result 与耗时
  if (serverMode.value) {
    try {
      // 入参归一化为普通对象，防止 sample 形态不对导致后端 400
      const res = await runtime.invokeMcpTool(service.id, tool.name, normalizeInvokeParams(tool.sample))
      debugResponse.value = JSON.stringify(
        {
          jsonrpc: '2.0',
          traceId: res.traceId,
          ok: res.ok,
          latencyMs: res.latencyMs,
          result: res.result,
          error: res.error,
        },
        null,
        2,
      )
      debugCost.value = res.latencyMs
      Message.success(`工具 ${tool.name} 调用完成`)
    } catch (e) {
      debugResponse.value = JSON.stringify({ ok: false, error: (e as Error).message }, null, 2)
      Message.error((e as Error).message || '调用失败')
    } finally {
      debugging.value = false
    }
    return
  }
  await new Promise((resolve) => setTimeout(resolve, 600))
  debugResponse.value = JSON.stringify(
    {
      jsonrpc: '2.0',
      id: 1,
      result: {
        content: [
          {
            type: 'text',
            text: `工具 ${tool?.name ?? 'tools/call'} 调用成功，返回 ${service.tools} 个可用工具`,
          },
        ],
        isError: false,
      },
    },
    null,
    2,
  )
  // 以服务 P95 为基准浮动生成耗时，模拟不同系统网关的真实延迟差异
  debugCost.value = Math.round(service.p95 * (0.7 + Math.random() * 0.5))
  debugging.value = false
  Message.success('调试请求已完成（模拟）')
}

/* ---------------- 服务注册 ---------------- */
// 注册服务弹窗可见性
const registerVisible = ref(false)
// 注册表单默认值：企业微信 + Streamable HTTP + OAuth2，覆盖最常见的接入组合
const registerForm = reactive({
  name: '',
  system: '企业微信',
  transport: 'Streamable HTTP',
  auth: 'OAuth2',
})

/** 打开注册弹窗：每次恢复默认值，避免沿用上一次填写的服务名与协议 */
function openRegister() {
  registerForm.name = ''
  registerForm.system = '企业微信'
  registerForm.transport = 'Streamable HTTP'
  registerForm.auth = 'OAuth2'
  registerVisible.value = true
}

/** 提交注册：后端模式真实注册并刷新台账，Mock 模式仅提示 */
async function submitRegister() {
  const name = registerForm.name.trim()
  if (!name) {
    Message.warning('请填写服务名称')
    return
  }
  if (serverMode.value) {
    try {
      await runtime.registerMcpService({
        name,
        system: registerForm.system,
        transport: registerForm.transport as McpService['transport'],
        auth: registerForm.auth as McpService['auth'],
      })
      services.value = await runtime.listMcpServices()
      registerVisible.value = false
      Message.success(`服务「${name}」已注册，当前为「调试中」，可在调试台验证连通性`)
    } catch (e) {
      Message.error((e as Error).message || '注册失败')
    }
    return
  }
  registerVisible.value = false
  Message.success(`服务「${name}」注册申请已提交，等待安全评审与连通性测试（演示）`)
}

/** 启停服务：后端模式真实切换状态并刷新；Mock 模式仅提示 */
async function toggleStatus(record: McpService) {
  if (!serverMode.value) {
    Message.warning('演示环境不支持启停，请连接后端服务后操作')
    return
  }
  const next: McpService['status'] = record.status === '已上架' ? '已下架' : '已上架'
  try {
    await runtime.updateMcpServiceStatus(record.id, next)
    services.value = await runtime.listMcpServices()
    Message.success(`服务已${next === '已上架' ? '上架' : '下架'}`)
  } catch (e) {
    Message.error((e as Error).message || '状态变更失败')
  }
}

// 首次进入拉取 MCP 服务清单；后端可用时走真实网关台账，否则回退一期 Mock
onMounted(async () => {
  try {
    serverMode.value = await runtimeAvailable()
    services.value = serverMode.value ? await runtime.listMcpServices() : await api.listMcp()
  } catch (e) {
    Message.error((e as Error).message || 'MCP 服务清单加载失败')
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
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
.tool-item {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 12px;
}
.tool-item b {
  font-size: 12.5px;
}
.tool-item p {
  font-size: 11.5px;
  color: var(--ink-2);
  line-height: 1.6;
  margin-top: 4px;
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
  max-height: 240px;
  overflow: auto;
}
</style>
