<template>
  <div class="mcp">
    <div class="page-head">
      <div>
        <h1>MCP 服务网关</h1>
        <div class="desc">
          统一纳管企业系统能力 · 通过 MCP 标准协议把工具安全地提供给智能体与工作流
        </div>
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
        :scroll="{ x: 1180 }"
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
          <a-table-column title="操作" :width="150" fixed="right">
            <template #cell="{ record }">
              <a-link @click="openDrawer(record.id, 'debug')">调试台</a-link>
              <a-divider direction="vertical" />
              <a-link @click="openDrawer(record.id, 'tools')">工具清单</a-link>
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

        <a-tabs v-model:active-key="drawerTab" type="rounded" class="mt16">
          <a-tab-pane key="tools" title="工具清单">
            <div class="tool-list">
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
 * MCP 服务网关
 * 用户场景：平台管理员盘点已接入的企业系统服务，查看传输协议、鉴权方式与调用健康度；
 * 开发者通过「工具清单」确认可用工具，在「调试台」查看请求/响应示例并模拟调用。
 * 开发逻辑：服务数据来自 api.listMcp；调试台的工具与响应由系统类型映射生成；
 * 服务注册仅做本地校验并 Message 提示，不写入 Mock 数据库。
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
import type { McpService } from '@/types'

interface McpTool {
  name: string
  method: 'GET' | 'POST'
  desc: string
  sample: Record<string, unknown>
}

const TRANSPORTS: McpService['transport'][] = ['Streamable HTTP', 'SSE', 'stdio']
const AUTHS: McpService['auth'][] = ['OAuth2', 'API Key', 'mTLS']
const SYSTEMS = ['企业微信', '会议系统', 'OA 系统', '文档系统', 'CRM 系统', '工单系统', '其他']

const services = ref<McpService[]>([])
const loading = ref(true)

const metrics = computed(() => {
  const online = services.value.filter((s) => s.status === '已上架').length
  const tools = services.value.reduce((sum, s) => sum + s.tools, 0)
  const calls = services.value.reduce((sum, s) => sum + s.calls, 0)
  const avgSuccess = services.value.length
    ? services.value.reduce((sum, s) => sum + s.successRate, 0) / services.value.length
    : 0
  return { online, tools, calls, avgSuccess: avgSuccess.toFixed(1) }
})

function statusClass(s: McpService['status']): string {
  return s === '已上架' ? 'success' : s === '调试中' ? 'warning' : ''
}

function authClass(a: McpService['auth']): string {
  return a === 'OAuth2' ? 'primary' : a === 'mTLS' ? 'purple' : 'cyan'
}

/* ---------------- 工具库（按系统映射） ---------------- */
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
const drawerVisible = ref(false)
const drawerTab = ref<string | number>('tools')
const current = ref<McpService | null>(null)
const debugging = ref(false)
const debugCost = ref(0)
const debugResponse = ref('')

const toolList = computed(() => {
  const system = current.value?.system ?? ''
  return TOOL_LIBRARY[system] ?? DEFAULT_TOOLS
})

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
  ]
})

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

function openDrawer(id: string, tab: 'tools' | 'debug') {
  current.value = services.value.find((s) => s.id === id) ?? null
  drawerTab.value = tab
  debugCost.value = 0
  resetResponse()
  drawerVisible.value = true
}

async function runDebug() {
  const service = current.value
  if (!service) return
  const tool = toolList.value[0]
  debugging.value = true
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
  debugCost.value = Math.round(service.p95 * (0.7 + Math.random() * 0.5))
  debugging.value = false
  Message.success('调试请求已完成（模拟）')
}

/* ---------------- 服务注册 ---------------- */
const registerVisible = ref(false)
const registerForm = reactive({
  name: '',
  system: '企业微信',
  transport: 'Streamable HTTP',
  auth: 'OAuth2',
})

function openRegister() {
  registerForm.name = ''
  registerForm.system = '企业微信'
  registerForm.transport = 'Streamable HTTP'
  registerForm.auth = 'OAuth2'
  registerVisible.value = true
}

function submitRegister() {
  const name = registerForm.name.trim()
  if (!name) {
    Message.warning('请填写服务名称')
    return
  }
  registerVisible.value = false
  Message.success(`服务「${name}」注册申请已提交，等待安全评审与连通性测试（演示）`)
}

onMounted(async () => {
  services.value = await api.listMcp()
  loading.value = false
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
  background: #fafbfc;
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
  background: #f7f8fa;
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
