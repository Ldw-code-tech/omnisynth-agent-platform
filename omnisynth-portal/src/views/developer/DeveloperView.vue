<template>
  <div class="developer">
    <div class="page-head">
      <div>
        <h1>开发者中心</h1>
      </div>
      <div class="acts">
        <a-button :loading="loading" @click="loadAll">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
      </div>
    </div>

    <a-tabs v-model:active-key="activeTab" type="rounded" class="dev-tabs">
      <!-- ================= MCP 工具接入 ================= -->
      <a-tab-pane key="mcp" title="MCP 工具接入">
        <div class="panel">
          <div class="panel-h">
            <div class="row gap8">
              <b>MCP 服务清单</b>
              <span class="chip">{{ services.length }} 个服务</span>
              <span class="chip success">{{ mcpStats.onlineServices }} 个已上架</span>
            </div>
            <a-button type="primary" @click="openRegister">
              <template #icon><icon-plus /></template>注册 MCP 服务
            </a-button>
          </div>

          <a-table :data="services" :pagination="false" row-key="id" :loading="loading">
            <template #columns>
              <a-table-column title="服务" :width="240">
                <template #cell="{ record }">
                  <b>{{ record.name }}</b>
                  <div class="small muted mono">{{ record.code }}</div>
                  <div class="small muted ellipsis">{{ record.endpoint || 'mock 端点' }}</div>
                </template>
              </a-table-column>
              <a-table-column title="系统" data-index="system" :width="110" />
              <a-table-column title="协议 / 鉴权" :width="170">
                <template #cell="{ record }">
                  <span class="chip cyan">{{ record.transport }}</span>
                  <span class="chip">{{ record.auth }}</span>
                </template>
              </a-table-column>
              <a-table-column title="工具" :width="80">
                <template #cell="{ record }"><span class="mono">{{ record.tools }}</span></template>
              </a-table-column>
              <a-table-column title="状态" :width="100">
                <template #cell="{ record }">
                  <span class="chip" :class="serviceStatusClass(record.status)">{{ record.status }}</span>
                </template>
              </a-table-column>
              <a-table-column title="健康" :width="110">
                <template #cell="{ record }">
                  <span class="chip" :class="healthClass(record.healthStatus)">
                    <span class="dot"></span>{{ record.healthStatus || '未知' }}
                  </span>
                </template>
              </a-table-column>
              <a-table-column title="调用 / 成功率" :width="150">
                <template #cell="{ record }">
                  <span class="mono">{{ record.calls.toLocaleString() }}</span>
                  <span class="small muted"> · {{ record.successRate }}%</span>
                </template>
              </a-table-column>
              <a-table-column title="操作" :width="380" fixed="right">
                <template #cell="{ record }">
                  <a-button size="mini" type="primary" @click="openTools(record)">工具与调试</a-button>
                  <a-button size="mini" style="margin-left: 6px" @click="openEditService(record)">编辑</a-button>
                  <a-button size="mini" style="margin-left: 6px" @click="checkHealth(record)">体检</a-button>
                  <a-button
                    size="mini"
                    style="margin-left: 6px"
                    :status="record.status === '已上架' ? 'warning' : 'success'"
                    @click="toggleService(record)"
                  >
                    {{ record.status === '已上架' ? '下架' : '上架' }}
                  </a-button>
                  <a-button size="mini" status="danger" style="margin-left: 6px" @click="removeService(record)">
                    删除
                  </a-button>
                </template>
              </a-table-column>
            </template>
          </a-table>
        </div>

        <div class="guide-grid mt16">
          <div class="panel">
            <div class="panel-h"><b>接入五步</b><span class="chip">MCP 工具</span></div>
            <div class="panel-b steps">
              <div v-for="(s, i) in MCP_STEPS" :key="s.title" class="step">
                <span class="step-no">{{ i + 1 }}</span>
                <div><b>{{ s.title }}</b></div>
              </div>
            </div>
          </div>
          <div class="panel">
            <div class="panel-h"><b>安全约束</b><span class="chip">网关内置</span></div>
            <div class="panel-b">
              <div v-for="s in MCP_SECURITY" :key="s" class="sec-item">
                <icon-safe class="sec-ic" /><span>{{ s }}</span>
              </div>
            </div>
          </div>
        </div>
      </a-tab-pane>

      <!-- ================= 智能体接入 ================= -->
      <a-tab-pane key="agents" title="智能体接入">
        <div class="panel">
          <div class="panel-h">
            <div class="row gap8">
              <b>第三方智能体</b>
              <span class="chip">{{ agents.length }} 个</span>
              <span class="chip warning">{{ pendingAgents }} 个待审核</span>
            </div>
            <a-button type="primary" @click="openAgentCreate">
              <template #icon><icon-plus /></template>接入智能体
            </a-button>
          </div>

          <a-table :data="agents" :pagination="false" row-key="id" :loading="loading">
            <template #columns>
              <a-table-column title="智能体" :width="250">
                <template #cell="{ record }">
                  <b>{{ record.name }}</b>
                  <div class="small muted mono">{{ record.id }}</div>
                </template>
              </a-table-column>
              <a-table-column title="业务域 / 场景组" :width="210">
                <template #cell="{ record }">
                  <div>{{ record.domain }}</div>
                  <div class="small muted">{{ record.group }}</div>
                </template>
              </a-table-column>
              <a-table-column title="形态" data-index="form" :width="120" />
              <a-table-column title="负责人" data-index="owner" :width="100" />
              <a-table-column title="状态" :width="100">
                <template #cell="{ record }">
                  <span class="chip" :class="agentStatusClass(record.status)">{{ record.status }}</span>
                </template>
              </a-table-column>
              <a-table-column title="调用 / 成功率" :width="150">
                <template #cell="{ record }">
                  <span class="mono">{{ record.calls.toLocaleString() }}</span>
                  <span class="small muted"> · {{ record.successRate }}%</span>
                </template>
              </a-table-column>
              <a-table-column title="更新时间" data-index="updatedAt" :width="120" />
              <a-table-column title="操作" :width="280" fixed="right">
                <template #cell="{ record }">
                  <a-button size="mini" @click="openAgentDetail(record)">详情</a-button>
                  <a-button
                    v-if="record.status === '草稿' || record.status === '已下线'"
                    size="mini" type="primary" style="margin-left: 6px"
                    @click="changeAgentStatus(record, 'submit')"
                  >提交审核</a-button>
                  <span
                    v-else-if="record.status === '待审核'"
                    class="small muted" style="margin-left: 8px"
                  >待审批 · 我的工作 → 我的审批</span>
                  <template v-else-if="record.status === '灰度中'">
                    <a-button
                      size="mini" type="primary" style="margin-left: 6px"
                      title="前置条件：审批通过进入灰度、灰度试运行无阻断问题、人工确认待办事项已处理；与工作台「全量发布」等价"
                      @click="changeAgentStatus(record, 'publish')"
                    >全量上线</a-button>
                    <a-button size="mini" status="warning" style="margin-left: 6px" @click="changeAgentStatus(record, 'offline')">下线</a-button>
                  </template>
                  <a-button
                    v-else-if="record.status === '已上线'"
                    size="mini" status="warning" style="margin-left: 6px"
                    @click="changeAgentStatus(record, 'offline')"
                  >下线</a-button>
                </template>
              </a-table-column>
            </template>
          </a-table>
        </div>

        <div class="panel mt16">
          <div class="panel-h"><b>智能体接入说明</b><span class="chip">生命周期</span></div>
          <div class="panel-b steps">
            <div v-for="(s, i) in AGENT_STEPS" :key="s.title" class="step">
              <span class="step-no">{{ i + 1 }}</span>
              <div><b>{{ s.title }}</b></div>
            </div>
          </div>
        </div>
      </a-tab-pane>

      <!-- ================= 接入规范 ================= -->
      <a-tab-pane key="apps" title="应用与密钥">
        <div class="row between mb12">
          <span></span>
          <a-button type="primary" @click="openAppCreate">
            <template #icon><icon-plus /></template>新建应用
          </a-button>
        </div>
        <div class="dev-app-grid">
          <div v-for="app in devApps" :key="app.id" class="panel dev-app-card">
            <div class="card-title">
              <b class="name">{{ app.name }}</b>
              <span class="chip" :class="app.environment === '生产' ? 'success' : 'primary'">{{ app.environment }}</span>
            </div>
            <div class="small mono muted app-endpoint">{{ app.endpoint || '未配置回调端点' }}</div>
            <div class="row between small app-meta">
              <span>调用 <b class="mono">{{ app.calls }}</b> 次</span>
              <span>密钥 <b class="mono">{{ app.keyCount }}</b> 个</span>
              <span class="chip" :class="app.status === '已上线' ? 'success' : 'warning'">{{ app.status }}</span>
            </div>
            <div class="row gap6 app-actions">
              <!-- 状态流转按钮：按当前状态给出合法流转（开发中→已上线，已上线→已停用，已停用→已上线） -->
              <a-button
                v-if="app.status === '开发中'"
                size="mini"
                status="success"
                @click="changeAppStatus(app, '已上线')"
              >上线</a-button>
              <a-button
                v-else-if="app.status === '已上线'"
                size="mini"
                status="warning"
                @click="changeAppStatus(app, '已停用')"
              >停用</a-button>
              <a-button
                v-else-if="app.status === '已停用'"
                size="mini"
                status="success"
                @click="changeAppStatus(app, '已上线')"
              >重新上线</a-button>
              <a-button size="mini" @click="openKeys(app)">密钥</a-button>
              <a-button size="mini" @click="runScan(app)">体检</a-button>
              <a-button size="mini" @click="openBilling(app)">账单</a-button>
              <a-button size="mini" @click="openAppEdit(app)">编辑</a-button>
              <a-button size="mini" status="danger" @click="removeDevApp(app)">删除</a-button>
            </div>
          </div>
        </div>
        <a-empty v-if="!devApps.length" description="暂无应用，点击「新建应用」开始接入" />
      </a-tab-pane>

      <a-tab-pane key="guide" title="接入规范">
        <div class="guide-grid">
          <div class="panel">
            <div class="panel-h"><b>MCP 工具接入</b><span class="chip">JSON-RPC</span></div>
            <div class="panel-b">
              <div v-for="(s, i) in MCP_STEPS" :key="s.title" class="spec-step">
                <div class="spec-head">
                  <span class="step-no">{{ i + 1 }}</span>
                  <b>{{ s.title }}</b>
                  <span class="chip spec-done">{{ s.where }}</span>
                </div>
                <div class="spec-desc">{{ s.desc }}</div>
                <div v-for="a in s.apis" :key="a" class="spec-api"><code>{{ a }}</code></div>
                <div v-if="s.tip" class="spec-tip">{{ s.tip }}</div>
              </div>
            </div>
          </div>
          <div class="panel">
            <div class="panel-h"><b>智能体接入</b><span class="chip">Agent Card</span></div>
            <div class="panel-b">
              <div v-for="(s, i) in AGENT_STEPS" :key="s.title" class="spec-step">
                <div class="spec-head">
                  <span class="step-no">{{ i + 1 }}</span>
                  <b>{{ s.title }}</b>
                  <span class="chip spec-done">{{ s.where }}</span>
                </div>
                <div class="spec-desc">{{ s.desc }}</div>
                <div v-for="a in s.apis" :key="a" class="spec-api"><code>{{ a }}</code></div>
                <div v-if="s.tip" class="spec-tip">{{ s.tip }}</div>
              </div>
            </div>
          </div>
        </div>

        <div class="panel mt16">
          <div class="panel-h"><b>调用约定</b><span class="small muted">对外接口，需携带 AppKey 鉴权</span></div>
          <div class="panel-b code-list">
            <div class="code-row"><span class="chip primary">MCP</span><code>POST /api/v1/mcp/services/{id}/invoke</code><span class="small muted">tools/call，参数经工具 Schema 校验</span></div>
            <div class="code-row"><span class="chip primary">MCP</span><code>POST /api/v1/mcp/services/{id}/health</code><span class="small muted">健康体检，返回可用性与耗时</span></div>
            <div class="code-row"><span class="chip primary">Agent</span><code>POST /api/v1/chat/sessions</code><span class="small muted">创建会话，随后 POST /sessions/{id}/messages 发消息</span></div>
            <div class="code-row"><span class="chip primary">Agent</span><code>POST /api/v1/chat/stream</code><span class="small muted">SSE 流式对话，逐段返回增量内容</span></div>
            <div class="code-row"><span class="chip primary">Agent</span><code>GET /api/v1/agents/{id}</code><span class="small muted">读取 Agent Card 与运行指标</span></div>
          </div>
        </div>

        <div class="panel mt16">
          <div class="panel-h"><b>鉴权与请求示例</b><span class="small muted">AppKey</span></div>
          <div class="panel-b">
            <div class="spec-note">在「应用与密钥」中创建应用并生成 AppKey，secret 仅在创建时返回一次，请立即保存。所有对外接口在请求头携带：</div>
            <pre class="spec-code">Authorization: Bearer {app_secret}
Content-Type: application/json</pre>
            <div class="spec-note">调用 MCP 工具示例：</div>
            <pre class="spec-code">curl -X POST https://{host}/api/v1/mcp/services/{id}/invoke \
  -H "Authorization: Bearer {app_secret}" \
  -H "Content-Type: application/json" \
  -d '{"tool":"query_contract","arguments":{"no":"HT-2026-001"}}'</pre>
            <div class="spec-note">发起一次智能体对话示例：</div>
            <pre class="spec-code"># 1) 创建会话
curl -X POST https://{host}/api/v1/chat/sessions \
  -H "Authorization: Bearer {app_secret}" \
  -H "Content-Type: application/json" \
  -d '{"agentId":"{agent_id}","title":"合同审查"}'

# 2) 发送消息
curl -X POST https://{host}/api/v1/chat/sessions/{sessionId}/messages \
  -H "Authorization: Bearer {app_secret}" \
  -H "Content-Type: application/json" \
  -d '{"content":"帮我审查这份合同的付款条款"}'</pre>
          </div>
        </div>
      </a-tab-pane>
    </a-tabs>

    <!-- 注册 MCP 服务 -->
    <a-modal v-model:visible="registerVisible" :title="editingId ? '编辑 MCP 服务' : '注册 MCP 服务'" :width="560" :on-before-ok="submitRegister" :ok-text="editingId ? '保存' : '注册'" cancel-text="取消">
      <a-form :model="registerForm" layout="vertical">
        <a-form-item label="服务名称" required>
          <a-input v-model="registerForm.name" placeholder="例如：合同系统服务" allow-clear />
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="所属系统">
            <a-select v-model="registerForm.system">
              <a-option v-for="s in SYSTEMS" :key="s" :value="s">{{ s }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="传输协议">
            <a-select v-model="registerForm.transport">
              <a-option value="Streamable HTTP">Streamable HTTP</a-option>
              <a-option value="SSE">SSE</a-option>
              <a-option value="stdio">stdio</a-option>
            </a-select>
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="鉴权方式">
            <a-select v-model="registerForm.auth">
              <a-option value="API Key">API Key</a-option>
              <a-option value="OAuth2">OAuth2</a-option>
              <a-option value="mTLS">mTLS</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="凭证引用">
            <a-input v-model="registerForm.secretRef" placeholder="env:OMNI_MCP_XXX，留空自动生成" allow-clear />
          </a-form-item>
        </div>
        <a-form-item label="服务端点">
          <a-input v-model="registerForm.endpoint" placeholder="https://mcp.example.com/tools，留空使用 mock 端点" allow-clear />
        </a-form-item>
        <a-form-item label="服务说明">
          <a-textarea v-model="registerForm.description" :auto-size="{ minRows: 2, maxRows: 4 }" placeholder="说明该服务提供的能力与使用场景" />
        </a-form-item>
        <div class="small muted">{{ editingId ? '修改后立即生效；凭证引用留空表示保持原值。' : '注册后进入「调试中」，完成工具登记与体检后可上架；凭证仅保存引用，不落库明文。' }}</div>
      </a-form>
    </a-modal>

    <!-- MCP 工具与调试 -->
    <a-drawer v-model:visible="toolsVisible" :width="720" unmount-on-close>
      <template #title>
        <div class="drawer-title">
          <b>{{ activeService?.name }}</b>
          <span class="chip">{{ activeService?.code }}</span>
          <span class="chip" :class="serviceStatusClass(activeService?.status || '')">{{ activeService?.status }}</span>
        </div>
      </template>

      <div class="row gap8 mb12">
        <a-button size="small" :loading="toolsLoading" @click="refreshTools">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
        <a-button size="small" :loading="syncing" @click="syncTools">
          <template #icon><icon-swap /></template>同步 tools/list
        </a-button>
        <a-button size="small" type="primary" @click="openToolCreate">
          <template #icon><icon-plus /></template>登记工具
        </a-button>
        <span class="small muted" style="margin-left: auto">端点：{{ activeService?.endpoint || 'mock' }}</span>
      </div>

      <a-spin :loading="toolsLoading" style="width: 100%">
        <div class="tool-list">
          <div v-for="tool in tools" :key="tool.id" class="tool-item">
            <div class="row between">
              <div class="row gap8">
                <span class="mono tool-name">{{ tool.name }}</span>
                <span class="chip cyan">{{ tool.method }}</span>
                <span class="chip" :class="tool.enabled ? 'success' : ''">{{ tool.enabled ? '启用' : '停用' }}</span>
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

      <div class="panel mt16">
        <div class="panel-h"><b>调试台</b><span class="small muted">真实调用，受限流与熔断保护</span></div>
        <div class="panel-b">
          <a-form :model="debugModel" layout="vertical">
            <a-form-item label="工具">
              <a-select v-model="invokeTool" placeholder="选择工具">
                <a-option v-for="t in tools.filter(x => x.enabled)" :key="t.id" :value="t.name">{{ t.name }}</a-option>
              </a-select>
            </a-form-item>
            <a-form-item label="参数（JSON）">
              <a-textarea v-model="invokeParams" :auto-size="{ minRows: 4, maxRows: 8 }" class="mono" />
            </a-form-item>
          </a-form>
          <div class="row gap8">
            <a-button type="primary" :loading="invoking" :disabled="!invokeTool" @click="invokeToolCall">发起调用</a-button>
            <span v-if="invokeResult" class="small muted">
              {{ invokeResult.ok ? '调用成功' : '调用失败' }} · {{ invokeResult.latencyMs }}ms · {{ invokeResult.traceId }}
            </span>
          </div>
          <pre v-if="invokeResult" class="invoke-result">{{ prettyJson(invokeResult.result ?? invokeResult.error) }}</pre>
        </div>
      </div>
    </a-drawer>

    <!-- 登记工具 -->
    <a-modal v-model:visible="toolVisible" :title="editingToolId ? '编辑 MCP 工具' : '登记 MCP 工具'" :width="540" :on-before-ok="submitTool" :ok-text="editingToolId ? '保存' : '登记'" cancel-text="取消">
      <a-form :model="toolForm" layout="vertical">
        <a-form-item label="工具名称" required>
          <a-input v-model="toolForm.name" placeholder="例如：query_contract" allow-clear />
        </a-form-item>
        <a-form-item label="工具描述">
          <a-input v-model="toolForm.description" placeholder="说明工具用途" allow-clear />
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="方法">
            <a-select v-model="toolForm.method">
              <a-option value="POST">POST</a-option>
              <a-option value="GET">GET</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="示例参数（JSON）">
          <a-textarea v-model="toolForm.sample" :auto-size="{ minRows: 3, maxRows: 6 }" class="mono" placeholder='{"contractId": "C-001"}' />
        </a-form-item>
        <div class="small muted">留空 Schema 时，系统会按示例参数自动推断入参结构。</div>
      </a-form>
    </a-modal>

    <!-- 接入智能体 -->
    <a-modal v-model:visible="agentVisible" title="接入智能体" :width="600" :on-before-ok="submitAgent" ok-text="创建草稿" cancel-text="取消">
      <a-form :model="agentForm" layout="vertical">
        <a-form-item label="接入方式" required>
          <a-radio-group v-model="agentForm.accessMode" type="button" @change="onAccessModeChange">
            <a-radio value="NATIVE">平台创建</a-radio>
            <a-radio value="LINK">链接接入</a-radio>
            <a-radio value="API">API 接入</a-radio>
          </a-radio-group>
          <div class="small muted">{{ ACCESS_MODE_TIP[agentForm.accessMode] }}</div>
        </a-form-item>
        <a-form-item label="智能体名称" required>
          <a-input v-model="agentForm.name" placeholder="例如：合同条款审查助手" allow-clear />
        </a-form-item>
        <!-- 链接接入：只需要落地页地址与展示信息 -->
        <template v-if="agentForm.accessMode === 'LINK'">
          <a-form-item label="接入链接" required>
            <a-input v-model="agentForm.externalUrl" placeholder="https://partner.example.com/agent/contract-review" allow-clear />
            <div class="small muted">用户点击后跳转到该地址使用第三方智能体，平台仅做统一入口与权限管控</div>
          </a-form-item>
        </template>
        <!-- API 接入：配置对端接口契约与密钥 -->
        <template v-else-if="agentForm.accessMode === 'API'">
          <a-form-item label="API 协议" required>
            <a-select v-model="agentForm.apiProtocol" @change="onApiProtocolChange">
              <a-option value="OPENAI">OpenAI 兼容（/chat/completions）</a-option>
              <a-option value="CUSTOM">自定义 HTTP 接口</a-option>
            </a-select>
            <div class="small muted">{{ agentForm.apiProtocol === 'CUSTOM'
              ? '填写完整请求地址，可自定义请求头与鉴权方式'
              : '填写服务根地址（如 https://api.openai.com/v1），平台按标准协议调用' }}</div>
          </a-form-item>
          <a-form-item :label="agentForm.apiProtocol === 'CUSTOM' ? '请求地址' : '服务地址（Base URL）'" required>
            <a-input v-model="agentForm.apiBaseUrl"
              :placeholder="agentForm.apiProtocol === 'CUSTOM' ? 'https://api.partner.com/v1/agent/invoke' : 'https://api.openai.com/v1'"
              allow-clear />
          </a-form-item>
          <a-form-item label="模型名称">
            <a-input v-model="agentForm.apiModel" placeholder="例如：gpt-4o-mini（自定义协议可留空）" allow-clear />
          </a-form-item>
          <a-form-item label="API 密钥">
            <a-input-password v-model="agentForm.apiKey" :placeholder="agentKeyPlaceholder" allow-clear />
            <div class="small muted">密钥加密后存储，保存后不再回显；留空表示不修改，已配置时清空输入框即清除</div>
          </a-form-item>
          <a-form-item label="自定义请求头">
            <a-textarea v-model="agentForm.apiHeaders" :auto-size="{ minRows: 2, maxRows: 4 }"
              placeholder='{"X-Org-Id": "omnisynth"}（JSON，不含密钥）' />
          </a-form-item>
        </template>
        <a-form-item label="业务分类" required>
          <a-select v-model="agentForm.agentType">
            <a-option value="通用智能体">通用智能体（职能类 / 日常辅助）</a-option>
            <a-option value="专业智能体">专业智能体（细分行业领域）</a-option>
          </a-select>
          <div class="small muted">合同 / 会议 / 财务 / 人力资源等职能场景选通用；细分行业领域选专业</div>
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="业务域">
            <a-input v-model="agentForm.domain" placeholder="业务域" allow-clear />
          </a-form-item>
          <a-form-item label="场景组">
            <a-input v-model="agentForm.group" placeholder="场景组" allow-clear />
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="形态">
            <a-select v-model="agentForm.form">
              <a-option v-for="f in AGENT_FORMS" :key="f" :value="f">{{ f }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="负责人">
            <a-input v-model="agentForm.owner" placeholder="负责人" allow-clear />
          </a-form-item>
          <a-form-item label="默认模型">
            <a-select v-model="agentForm.modelId" placeholder="选择模型" allow-clear>
              <a-option v-for="m in models.filter(x => x.status === '启用')" :key="m.id" :value="m.id">{{ m.name }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="关联工作流">
          <a-select v-model="agentForm.workflowId" placeholder="可选：绑定已发布工作流" allow-clear>
            <a-option v-for="w in workflows" :key="w.id" :value="w.id">{{ w.name }}（{{ w.status }}）</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="智能体说明">
          <a-textarea v-model="agentForm.description" :auto-size="{ minRows: 2, maxRows: 4 }" placeholder="描述能力边界、输入输出与使用场景" />
        </a-form-item>
        <a-form-item label="含高风险动作">
          <a-switch v-model="agentForm.hitl" />
          <span class="small muted" style="margin-left: 8px">开启后高风险动作必须人工确认</span>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 智能体详情 / Agent Card -->
    <a-drawer v-model:visible="agentDetailVisible" :width="640" unmount-on-close>
      <template #title>
        <div class="drawer-title">
          <b>{{ agentDetail?.name }}</b>
          <span class="chip" :class="agentStatusClass(agentDetail?.status || '')">{{ agentDetail?.status }}</span>
        </div>
      </template>
      <template v-if="agentDetail">
        <div class="detail-grid">
          <div><span class="muted">ID</span><b class="mono">{{ agentDetail.id }}</b></div>
          <div><span class="muted">版本</span><b>{{ agentDetail.version }}</b></div>
          <div><span class="muted">业务域</span><b>{{ agentDetail.domain }}</b></div>
          <div><span class="muted">场景组</span><b>{{ agentDetail.group }}</b></div>
          <div><span class="muted">负责人</span><b>{{ agentDetail.owner }}</b></div>
          <div><span class="muted">模型</span><b class="mono">{{ agentDetail.modelId || '默认路由' }}</b></div>
          <div><span class="muted">工作流</span><b class="mono">{{ agentDetail.workflowId || '未绑定' }}</b></div>
          <div><span class="muted">人工确认</span><b>{{ agentDetail.hitl ? '强制' : '按策略' }}</b></div>
        </div>
        <div v-if="agentDetail.accessMode && agentDetail.accessMode !== 'NATIVE'" class="panel mt16">
          <div class="panel-h">
            <b>接入方式</b>
            <span class="chip">{{ agentDetail.accessMode === 'LINK' ? '链接接入' : 'API 接入' }}</span>
          </div>
          <div class="panel-b">
            <div v-if="agentDetail.accessMode === 'LINK'" class="input-row">
              <span class="muted">接入链接</span>
              <a :href="agentDetail.externalUrl" target="_blank" rel="noopener" class="mono">{{ agentDetail.externalUrl }}</a>
            </div>
            <template v-else>
              <div class="input-row">
                <span class="muted">API 协议</span>
                <b>{{ agentDetail.apiProtocol === 'CUSTOM' ? '自定义 HTTP' : 'OpenAI 兼容' }}</b>
              </div>
              <div class="input-row">
                <span class="muted">接口地址</span>
                <b class="mono">{{ agentDetail.apiBaseUrl }}</b>
              </div>
              <div v-if="agentDetail.apiModel" class="input-row">
                <span class="muted">模型</span>
                <b class="mono">{{ agentDetail.apiModel }}</b>
              </div>
              <div class="input-row">
                <span class="muted">密钥</span>
                <span class="chip" :class="agentDetail.apiKeyConfigured ? 'success' : ''">
                  {{ agentDetail.apiKeyConfigured ? '已配置（加密存储）' : '未配置' }}
                </span>
              </div>
            </template>
          </div>
        </div>
        <div class="panel mt16">
          <div class="panel-h"><b>能力清单</b><span class="chip">{{ agentDetail.capabilities.length }} 项</span></div>
          <div class="panel-b chips">
            <span v-for="c in agentDetail.capabilities" :key="c" class="chip">{{ c }}</span>
            <span v-if="!agentDetail.capabilities.length" class="small muted">未配置能力清单</span>
          </div>
        </div>
        <div class="panel mt16">
          <div class="panel-h"><b>输入参数</b><span class="chip">{{ agentDetail.inputs.length }} 项</span></div>
          <div class="panel-b">
            <div v-for="i in agentDetail.inputs" :key="i.name" class="input-row">
              <span class="mono">{{ i.name }}</span>
              <span class="chip">{{ i.type }}</span>
              <span class="chip" :class="i.required ? 'warning' : ''">{{ i.required ? '必填' : '选填' }}</span>
              <span class="small muted">{{ i.desc }}</span>
            </div>
            <a-empty v-if="!agentDetail.inputs.length" description="未定义输入参数" />
          </div>
        </div>
        <div class="panel mt16">
          <div class="panel-h"><b>版本历史</b><span class="small muted">支持对比与回滚</span></div>
          <div class="panel-b">
            <div v-for="(v, i) in agentVersions" :key="v.version" class="version-row">
              <div>
                <b class="mono">{{ v.version }}</b>
                <div class="small muted">{{ v.savedAt }} · {{ v.operator }} · {{ v.note }}</div>
              </div>
              <div class="row gap6">
                <a-button
                  v-if="i + 1 < agentVersions.length"
                  size="mini"
                  @click="compareAgentVersion(v.version, previousAgentVersion(i))"
                >对比上一版</a-button>
                <a-button
                  v-if="i > 0"
                  size="mini" status="warning"
                  :loading="agentRolling"
                  @click="rollbackAgentVersion(v.version)"
                >回滚</a-button>
              </div>
            </div>
            <a-empty v-if="!agentVersions.length" description="暂无版本记录" />
          </div>
        </div>
        <div class="panel mt16">
          <div class="panel-h"><b>Agent Card</b><span class="small muted">对外接入契约</span></div>
          <div class="panel-b"><pre class="agent-card">{{ agentCard }}</pre></div>
        </div>
      </template>
    </a-drawer>

    <!-- 智能体版本对比 -->
    <!-- 应用新建 / 编辑 -->
    <a-modal
      v-model:visible="devAppVisible"
      :title="editingAppId ? '编辑应用' : '新建应用'"
      :width="520"
      :on-before-ok="submitDevApp"
      :ok-text="editingAppId ? '保存' : '创建'"
      cancel-text="取消"
    >
      <a-form :model="devAppForm" layout="vertical">
        <a-form-item label="应用名称" required>
          <a-input v-model="devAppForm.name" :max-length="60" show-word-limit />
        </a-form-item>
        <a-form-item label="环境">
          <a-radio-group v-model="devAppForm.environment" type="button">
            <a-radio value="沙箱">沙箱</a-radio>
            <a-radio value="生产">生产</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item label="回调端点">
          <a-input v-model="devAppForm.endpoint" placeholder="https://api.example.com/omnisynth/callback" />
        </a-form-item>
        <a-form-item label="应用说明">
          <a-textarea v-model="devAppForm.description" :auto-size="{ minRows: 2, maxRows: 4 }" :max-length="200" show-word-limit />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- AppKey 管理 -->
    <a-drawer v-model:visible="keyDrawerVisible" :width="520" :title="`密钥管理 · ${activeDevApp?.name || ''}`">
      <div class="row gap8 mb12">
        <a-input v-model="newKeyName" placeholder="密钥名称，如 生产网关" style="flex: 1" />
        <a-input-number v-model="newKeyQuota" :min="0" placeholder="调用配额" style="width: 130px" />
        <a-button type="primary" @click="createKey">生成</a-button>
      </div>
      <a-alert v-if="newSecret" type="success" class="mb12">
        新密钥仅展示一次，请立即保存：
        <div class="mono secret-text">{{ newSecret }}</div>
      </a-alert>
      <div v-for="k in appKeys" :key="k.id" class="key-row">
        <div>
          <b class="mono">{{ k.prefix }}</b>
          <span class="chip" :class="k.status === '启用' ? 'success' : 'danger'" style="margin-left: 6px">{{ k.status }}</span>
          <div class="small muted">{{ k.name }} · {{ k.environment }} · 已用 {{ k.calls }} 次 · {{ k.createdAt }}</div>
        </div>
        <a-button v-if="k.status === '启用'" size="mini" status="danger" @click="revokeKey(k)">吊销</a-button>
      </div>
      <a-empty v-if="!appKeys.length" description="暂无密钥，先生成一个用于接入" />

      <!-- AppKey 校验：粘贴完整密钥联调网关鉴权，不保存明文 -->
      <div class="verify-box">
        <div class="small strong mb8">AppKey 校验</div>
        <div class="row gap8">
          <a-input
            v-model="verifyKey"
            placeholder="粘贴完整 AppKey（prefix.secret）"
            allow-clear
            @press-enter="runVerify"
          />
          <a-button :loading="verifying" @click="runVerify">校验</a-button>
        </div>
        <a-alert v-if="verifyResult?.ok" type="success" class="mt8">校验通过：密钥有效，可通过网关正常调用。</a-alert>
        <a-alert v-else-if="verifyResult" type="error" class="mt8">校验失败：{{ verifyResult.message }}</a-alert>
      </div>
    </a-drawer>

    <!-- 安全体检 -->
    <a-modal v-model:visible="scanVisible" title="应用安全体检" :width="560" :footer="false">
      <template v-if="scanResult">
        <div class="row gap12 mb12">
          <div class="scan-score" :class="scanResult.score >= 80 ? 'ok' : 'warn'">{{ scanResult.score }}</div>
          <div>
            <b>体检得分</b>
            <div class="small muted">扫描时间 {{ scanResult.scannedAt }} · 共 {{ scanResult.findings.length }} 项建议</div>
          </div>
        </div>
        <div v-for="f in scanResult.findings" :key="f.item" class="scan-item">
          <span class="chip" :class="f.level === '高' ? 'danger' : f.level === '中' ? 'warning' : 'primary'">{{ f.level }}</span>
          <b>{{ f.item }}</b>
          <div class="small muted">{{ f.advice }}</div>
        </div>
        <a-empty v-if="!scanResult.findings.length" description="未发现风险项，可以继续上架" />
      </template>
    </a-modal>

    <!-- 月度账单 -->
    <a-modal v-model:visible="billingVisible" title="月度账单与分润" :width="560" :footer="false">
      <div class="row gap8 mb12">
        <a-input v-model="billingPeriod" placeholder="账期 yyyy-MM，默认本月" style="width: 180px" />
        <a-button size="small" @click="loadBilling">查询</a-button>
      </div>
      <template v-if="billing">
        <div class="bill-grid">
          <div class="bill-item"><span>调用次数</span><b>{{ billing.calls }}</b></div>
          <div class="bill-item"><span>Token 消耗</span><b>{{ billing.tokens }}</b></div>
          <div class="bill-item"><span>账单金额</span><b>¥{{ billing.amount }}</b></div>
          <div class="bill-item"><span>分润（{{ (billing.revenueShareRate * 100).toFixed(0) }}%）</span><b>¥{{ billing.revenueShare }}</b></div>
        </div>
        <div class="small muted mt8">
          计价：调用 ¥{{ billing.callUnitPrice }}/次 · Token ¥{{ billing.tokenUnitPrice }}/个 · 账期 {{ billing.period }}
        </div>
      </template>
    </a-modal>

    <a-modal v-model:visible="agentDiffVisible" title="智能体版本对比" :width="600" :footer="false">
      <template v-if="agentDiff">
        <div class="notice info">{{ agentDiff.summary }}</div>
        <div class="row gap6 wrap mt12">
          <span v-for="f in agentDiff.changedFields || []" :key="f" class="chip warning">{{ f }}</span>
          <span v-if="!(agentDiff.changedFields || []).length" class="small muted">两个版本配置一致</span>
        </div>
      </template>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 开发者中心
 * 页面职责：把后端 MCP 网关与智能体生命周期能力完整暴露为第三方接入控制台。
 * 数据来源：runtime MCP 接口 + api 智能体/模型/工作流接口，全部真实调用，不做本地演示数据。
 * 关键流程：MCP 注册 → 工具同步/登记 → 调试调用 → 体检 → 上架；智能体创建 → 提交 → 灰度 → 上线。
 */
import { computed, onMounted, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconApps, IconPlus, IconRefresh, IconSafe, IconSwap, IconThunderbolt,
  IconTool, IconUserGroup
} from '@arco-design/web-vue/es/icon'
import {
  api, type DevAppView, type DevBilling, type DevKeyView, type DevScanResult,
  type VersionDiffView, type VersionItemView
} from '@/api'
import { runtime } from '@/api/runtime'
import { useUserStore } from '@/stores/user'
import type { Agent, AgentForm, LifecycleStatus, McpInvokeResult, McpService, McpStats, McpToolView, ModelItem, Priority, Workflow } from '@/types'

const user = useUserStore()
const activeTab = ref('mcp')

/* ================= 开发者应用与 AppKey ================= */
const devApps = ref<DevAppView[]>([])
const devAppVisible = ref(false)
const editingAppId = ref('')
const devAppForm = ref({ name: '', description: '', endpoint: '', environment: '沙箱' })
const keyDrawerVisible = ref(false)
const activeDevApp = ref<DevAppView | null>(null)
const appKeys = ref<DevKeyView[]>([])
const newKeyName = ref('')
const newKeyQuota = ref(0)
const newSecret = ref('')
const scanVisible = ref(false)
const scanResult = ref<DevScanResult | null>(null)
const billingVisible = ref(false)
const billing = ref<DevBilling | null>(null)
const billingPeriod = ref('')
const loading = ref(false)

const services = ref<McpService[]>([])
const mcpStats = ref<McpStats>({
  totalServices: 0, onlineServices: 0, totalTools: 0, totalCalls: 0, avgSuccessRate: 0, avgP95: 0
})
const agents = ref<Agent[]>([])
const models = ref<ModelItem[]>([])
const workflows = ref<Workflow[]>([])

const pendingAgents = computed(() => agents.value.filter(a => a.status === '待审核').length)

const SYSTEMS = ['企业微信', '会议系统', 'OA', '文档系统', 'CRM', '合同系统', '其他']
const AGENT_FORMS: AgentForm[] = ['监测预警型', '流程执行型', '内容生成型', '检索问答型', '审核校验型', '交互服务型']
interface SpecStep { title: string; where: string; desc: string; apis: string[]; tip?: string }

const MCP_STEPS: SpecStep[] = [
  {
    title: '注册服务', where: '本页 · 注册 MCP 服务',
    desc: '填写服务名称、所属系统、传输协议与真实端点地址，凭证以 env: 或 prop: 引用方式配置，不直接存明文。',
    apis: ['POST /api/v1/mcp/services'],
    tip: '端点需通过主机白名单校验，私网地址默认拒绝。'
  },
  {
    title: '准备工具', where: '本页 · 工具列表',
    desc: '在服务下声明可被调用的工具，逐个定义入参 Schema。也可从端点自动同步已有工具定义。',
    apis: ['POST /api/v1/mcp/services/{id}/tools', 'POST /api/v1/mcp/services/{id}/tools/sync'],
    tip: 'Schema 会作为调用时的入参校验依据，必填项与类型需准确。'
  },
  {
    title: '调试调用', where: '本页 · 调试',
    desc: '用真实参数发起一次 tools/call，确认返回结构与业务预期一致，再进入下一步。',
    apis: ['POST /api/v1/mcp/services/{id}/invoke'],
    tip: '调试期建议使用测试系统凭证，避免污染生产数据。'
  },
  {
    title: '健康体检', where: '本页 · 健康体检',
    desc: '触发一次连通性与可用性探测，记录响应耗时；连续失败会进入熔断，需排查后重新体检。',
    apis: ['POST /api/v1/mcp/services/{id}/health'],
  },
  {
    title: '发布上架', where: '本页 · 服务状态',
    desc: '将服务状态切换为发布态，此后可被平台内智能体与工作流引用；下线走同一接口回退。',
    apis: ['POST /api/v1/mcp/services/{id}/status'],
    tip: '发布、下架与每次调用都会写入审计日志。'
  }
]

const AGENT_STEPS: SpecStep[] = [
  {
    title: '创建草稿', where: '本页 · 接入智能体',
    desc: '选择接入方式：平台创建填写提示词与模型；链接接入填写外部落地页地址；API 接入填写协议、地址、模型与密钥。保存后为草稿态。',
    apis: ['POST /api/v1/agents', 'PUT /api/v1/agents/{id}'],
    tip: 'API 接入密钥加密落库，接口只返回是否已配置。'
  },
  {
    title: '提交审核', where: '本页 · 提交审核',
    desc: '草稿信息补全后提交审核，平台校验名称唯一性、必填字段与接入配置完整性。',
    apis: ['POST /api/v1/agents/{id}/submit'],
    tip: '审核驳回会退回草稿态，修改后可再次提交。'
  },
  {
    title: '灰度发布', where: '本页 · 发布',
    desc: '通过审核后先小范围可见，验证真实调用链路的成功率与满意度，确认无异常再放开全量。',
    apis: ['POST /api/v1/agents/{id}/publish'],
  },
  {
    title: '全量上线', where: '智能体广场',
    desc: '全量发布后出现在智能体广场，按可见范围与调用作用域对使用方开放，运行指标开始累计。',
    apis: ['GET /api/v1/agents/{id}'],
    tip: '上线前请确认 Agent Card 与输入参数说明准确。'
  },
  {
    title: '下线治理', where: '本页 · 下线',
    desc: '出现故障或业务调整时可下线停用，已产生的会话与指标保留；需要恢复时重新发布即可。',
    apis: ['POST /api/v1/agents/{id}/offline'],
  }
]
const MCP_SECURITY = [
  '凭证仅保存 env: / prop: 引用，响应中不回显明文。',
  '真实端点受主机白名单与私网访问限制，防止 SSRF。',
  '调用前按工具 Schema 校验必填项与类型，参数体积受限。',
  '单服务滑动窗口限流 + 连续失败熔断，保护下游系统。',
  '每次注册、上架、调用与体检均写入审计日志。'
]

onMounted(loadAll)

async function loadAll() {
  loading.value = true
  try {
    const [serviceList, stats, agentList, modelList, workflowList, appList] = await Promise.all([
      runtime.listMcpServices(),
      runtime.mcpStats(),
      api.listAgents(),
      api.listModels(),
      api.listWorkflows(),
      api.listDevApps().catch(() => [] as DevAppView[])
    ])
    services.value = serviceList
    mcpStats.value = stats
    agents.value = agentList
    models.value = modelList
    workflows.value = workflowList
    devApps.value = appList
  } catch (e) {
    Message.error((e as Error).message || '加载开发者中心数据失败')
  } finally {
    loading.value = false
  }
}

/* ================= 应用：新建 / 编辑 / 删除 ================= */
function openAppCreate() {
  editingAppId.value = ''
  devAppForm.value = { name: '', description: '', endpoint: '', environment: '沙箱' }
  devAppVisible.value = true
}

function openAppEdit(app: DevAppView) {
  editingAppId.value = app.id
  devAppForm.value = {
    name: app.name,
    description: app.description,
    endpoint: app.endpoint,
    environment: app.environment
  }
  devAppVisible.value = true
}

async function submitDevApp(): Promise<boolean> {
  const name = devAppForm.value.name.trim()
  if (!name) {
    Message.warning('请填写应用名称')
    return false
  }
  const payload = {
    name,
    description: devAppForm.value.description.trim(),
    endpoint: devAppForm.value.endpoint.trim(),
    environment: devAppForm.value.environment
  }
  try {
    if (editingAppId.value) {
      const updated = await api.updateDevApp(editingAppId.value, payload)
      const index = devApps.value.findIndex(app => app.id === updated.id)
      if (index >= 0) devApps.value[index] = updated
      Message.success('应用已更新')
    } else {
      devApps.value = [await api.createDevApp(payload), ...devApps.value]
      Message.success('应用已创建')
    }
    devAppVisible.value = false
    return true
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
    return false
  }
}

/** 应用状态流转：按当前状态给出合法流转（开发中→已上线，已上线→已停用，已停用→已上线），调用新接口后刷新列表 */
async function changeAppStatus(app: DevAppView, status: '已上线' | '已停用') {
  try {
    await api.updateDevApp(app.id, { status })
    // 与列表加载口径一致地刷新应用列表
    devApps.value = await api.listDevApps()
    Message.success(`「${app.name}」状态已更新为${status}`)
  } catch (e) {
    Message.error((e as Error).message || '状态更新失败')
  }
}

function removeDevApp(app: DevAppView) {
  Modal.confirm({
    title: '删除应用',
    content: `确认删除「${app.name}」？其 AppKey 与用量记录将一并清理。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        await api.deleteDevApp(app.id)
        devApps.value = devApps.value.filter(item => item.id !== app.id)
        Message.success('应用已删除')
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    }
  })
}

/* ================= AppKey ================= */
async function openKeys(app: DevAppView) {
  activeDevApp.value = app
  newSecret.value = ''
  newKeyName.value = ''
  newKeyQuota.value = 0
  verifyKey.value = ''
  verifyResult.value = null
  keyDrawerVisible.value = true
  await loadKeys(app.id)
}

async function loadKeys(appId: string) {
  try {
    appKeys.value = await api.listAppKeys(appId)
  } catch (e) {
    Message.error((e as Error).message || '加载密钥失败')
  }
}

async function createKey() {
  if (!activeDevApp.value) return
  try {
    const created = await api.createAppKey(activeDevApp.value.id, {
      name: newKeyName.value.trim() || '默认密钥',
      callQuota: newKeyQuota.value
    })
    newSecret.value = created.secret
    await loadKeys(activeDevApp.value.id)
    Message.success('密钥已生成')
  } catch (e) {
    Message.error((e as Error).message || '生成密钥失败')
  }
}

function revokeKey(key: DevKeyView) {
  if (!activeDevApp.value) return
  Modal.confirm({
    title: '吊销密钥',
    content: `确认吊销 ${key.prefix}？吊销后使用该密钥的调用将立即失败。`,
    okText: '吊销',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        await api.revokeAppKey(activeDevApp.value!.id, key.id)
        await loadKeys(activeDevApp.value!.id)
        Message.success('密钥已吊销')
      } catch (e) {
        Message.error((e as Error).message || '吊销失败')
      }
    }
  })
}

/* ================= AppKey 校验 ================= */
// 待校验的完整密钥（仅驻留内存，不落库）
const verifyKey = ref('')
const verifying = ref(false)
// 校验结果：ok=通过；否则 message 为后端返回的失败原因
const verifyResult = ref<{ ok: boolean; message: string } | null>(null)

/** 调用后端 /developer/verify 校验密钥有效性，成功与失败都明确反馈 */
async function runVerify() {
  const key = verifyKey.value.trim()
  if (!key) {
    Message.warning('请输入要校验的 AppKey')
    return
  }
  verifying.value = true
  verifyResult.value = null
  try {
    await api.verifyAppKey(key)
    verifyResult.value = { ok: true, message: '' }
  } catch (e) {
    verifyResult.value = { ok: false, message: (e as Error).message || '密钥无效' }
  } finally {
    verifying.value = false
  }
}

/* ================= 安全体检与账单 ================= */
async function runScan(app: DevAppView) {
  try {
    scanResult.value = await api.scanDevApp(app.id)
    scanVisible.value = true
  } catch (e) {
    Message.error((e as Error).message || '体检失败')
  }
}

async function openBilling(app: DevAppView) {
  activeDevApp.value = app
  billingPeriod.value = ''
  billingVisible.value = true
  await loadBilling()
}

async function loadBilling() {
  if (!activeDevApp.value) return
  try {
    billing.value = await api.devBilling(activeDevApp.value.id, billingPeriod.value.trim())
  } catch (e) {
    Message.error((e as Error).message || '账单加载失败')
  }
}

/* ================= MCP 服务 ================= */
const registerVisible = ref(false)
const editingId = ref<string | null>(null)
const registerForm = ref({
  name: '', system: '其他', transport: 'Streamable HTTP', auth: 'API Key',
  endpoint: '', secretRef: '', description: ''
})

function openRegister() {
  editingId.value = null
  Object.assign(registerForm.value, {
    name: '', system: '其他', transport: 'Streamable HTTP', auth: 'API Key',
    endpoint: '', secretRef: '', description: ''
  })
  registerVisible.value = true
}

/** 编辑服务：只回填可修改字段，凭证引用不在响应中回显 */
function openEditService(service: McpService) {
  editingId.value = service.id
  Object.assign(registerForm.value, {
    name: service.name,
    system: service.system,
    transport: service.transport,
    auth: service.auth,
    endpoint: service.endpoint || '',
    secretRef: '',
    description: service.description || ''
  })
  registerVisible.value = true
}

async function submitRegister(): Promise<boolean> {
  const name = registerForm.value.name.trim()
  if (!name) {
    Message.warning('请填写服务名称')
    return false
  }
  const payload = {
    name,
    system: registerForm.value.system,
    transport: registerForm.value.transport as McpService['transport'],
    auth: registerForm.value.auth as McpService['auth'],
    endpoint: registerForm.value.endpoint.trim(),
    description: registerForm.value.description.trim()
  }
  const secretRef = registerForm.value.secretRef.trim()
  try {
    if (editingId.value) {
      await runtime.updateMcpService(editingId.value, secretRef ? { ...payload, secretRef } : payload)
      Message.success('服务配置已更新')
    } else {
      await runtime.registerMcpService({
        ...payload,
        endpoint: payload.endpoint || undefined,
        description: payload.description || undefined,
        secretRef: secretRef || undefined
      })
      Message.success('服务已注册，当前为调试中')
    }
    registerVisible.value = false
    await loadAll()
    return true
  } catch (e) {
    Message.error((e as Error).message || (editingId.value ? '保存失败' : '注册失败'))
    return false
  }
}

async function toggleService(service: McpService) {
  const next: McpService['status'] = service.status === '已上架' ? '已下架' : '已上架'
  try {
    await runtime.updateMcpServiceStatus(service.id, next)
    Message.success(next === '已上架' ? '服务已上架' : '服务已下架')
    await loadAll()
  } catch (e) {
    Message.error((e as Error).message || '状态变更失败')
  }
}

async function checkHealth(service: McpService) {
  try {
    const result = await runtime.checkMcpHealth(service.id)
    if (result.ok) Message.success(`${service.name}：${result.message}`)
    else Message.warning(`${service.name}：${result.message}`)
    await loadAll()
  } catch (e) {
    Message.error((e as Error).message || '体检失败')
  }
}

function removeService(service: McpService) {
  Modal.confirm({
    title: '删除 MCP 服务',
    content: `确认删除「${service.name}」及其工具定义？已上架服务需先下架。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        await runtime.deleteMcpService(service.id)
        Message.success('服务已删除')
        await loadAll()
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    }
  })
}

/* ================= 工具与调试 ================= */
const toolsVisible = ref(false)
const toolsLoading = ref(false)
const syncing = ref(false)
const activeService = ref<McpService | null>(null)
const tools = ref<McpToolView[]>([])
const invokeTool = ref('')
const invokeParams = ref('{}')
const debugModel: Record<string, unknown> = {}
const invoking = ref(false)
const invokeResult = ref<McpInvokeResult | null>(null)

async function openTools(service: McpService) {
  activeService.value = service
  toolsVisible.value = true
  invokeResult.value = null
  await refreshTools()
}

async function refreshTools() {
  if (!activeService.value) return
  toolsLoading.value = true
  try {
    tools.value = await runtime.listMcpTools(activeService.value.id)
    if (!tools.value.some(t => t.name === invokeTool.value)) {
      invokeTool.value = tools.value.find(t => t.enabled)?.name || ''
      invokeParams.value = JSON.stringify(tools.value.find(t => t.enabled)?.sample || {}, null, 2)
    }
  } catch (e) {
    Message.error((e as Error).message || '加载工具失败')
  } finally {
    toolsLoading.value = false
  }
}

async function syncTools() {
  if (!activeService.value) return
  syncing.value = true
  try {
    tools.value = await runtime.syncMcpTools(activeService.value.id)
    Message.success(`已同步 ${tools.value.length} 个工具`)
    await loadAll()
  } catch (e) {
    Message.error((e as Error).message || '同步失败')
  } finally {
    syncing.value = false
  }
}

function pickTool(tool: McpToolView) {
  invokeTool.value = tool.name
  invokeParams.value = JSON.stringify(tool.sample || {}, null, 2)
  invokeResult.value = null
}

async function invokeToolCall() {
  if (!activeService.value || !invokeTool.value) return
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
    invokeResult.value = await runtime.invokeMcpTool(activeService.value.id, invokeTool.value, params)
    Message.success(`调用成功 · ${invokeResult.value.latencyMs}ms`)
    await loadAll()
  } catch (e) {
    Message.error((e as Error).message || '调用失败')
  } finally {
    invoking.value = false
  }
}

/* ================= 工具登记 / 编辑 / 删除 ================= */
const toolVisible = ref(false)
const editingToolId = ref('')
const toolForm = ref({ name: '', description: '', method: 'POST', sample: '{\n  \n}' })

function openToolCreate() {
  editingToolId.value = ''
  Object.assign(toolForm.value, { name: '', description: '', method: 'POST', sample: '{\n  \n}' })
  toolVisible.value = true
}

function openToolEdit(tool: McpToolView) {
  editingToolId.value = tool.id
  Object.assign(toolForm.value, {
    name: tool.name,
    description: tool.description || '',
    method: tool.method || 'POST',
    sample: JSON.stringify(tool.sample || {}, null, 2)
  })
  toolVisible.value = true
}

async function submitTool(): Promise<boolean> {
  if (!activeService.value) return false
  const name = toolForm.value.name.trim()
  if (!name) {
    Message.warning('请填写工具名称')
    return false
  }
  const payload = {
    name,
    description: toolForm.value.description.trim(),
    method: toolForm.value.method,
    sample: toolForm.value.sample.trim() || '{}'
  }
  try {
    if (editingToolId.value) {
      await runtime.updateMcpTool(activeService.value.id, editingToolId.value, payload)
      Message.success('工具已更新')
    } else {
      await runtime.addMcpTool(activeService.value.id, payload)
      Message.success('工具已登记')
    }
    toolVisible.value = false
    await refreshTools()
    await loadAll()
    return true
  } catch (e) {
    Message.error((e as Error).message || (editingToolId.value ? '更新失败' : '登记失败'))
    return false
  }
}

function removeTool(tool: McpToolView) {
  if (!activeService.value) return
  Modal.confirm({
    title: '删除工具',
    content: `确认删除工具「${tool.name}」？引用该工具的工作流需要同步调整。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        tools.value = await runtime.deleteMcpTool(activeService.value!.id, tool.id)
        Message.success('工具已删除')
        await loadAll()
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    }
  })
}

/* ================= 智能体接入 ================= */
const agentVisible = ref(false)
const agentForm = ref({
  name: '', domain: '会议全流程智能保障', group: '会议管理', form: '内容生成型' as AgentForm,
  agentType: '通用智能体' as Agent['agentType'],
  owner: user.name || '', priority: 'P1' as Priority, modelId: '', workflowId: '',
  description: '', hitl: false,
  // 第三方接入：默认平台创建，切换后按方式校验对应字段
  accessMode: 'NATIVE' as NonNullable<Agent['accessMode']>,
  externalUrl: '', apiProtocol: 'OPENAI', apiBaseUrl: '', apiModel: '', apiHeaders: '', apiKey: ''
})

/** 接入方式说明：让接入人在弹窗里直接看懂三种方式的差别 */
const ACCESS_MODE_TIP: Record<string, string> = {
  NATIVE: '在平台内编排提示词、模型与知识库，由平台直接运行',
  LINK: '仅登记第三方智能体的访问链接，用户点击后跳转使用',
  API: '通过 HTTP 调用第三方智能体服务，由平台统一鉴权与转发'
}

/** 已配置密钥时提示「留空不修改」，避免误以为密钥丢失 */
const agentKeyPlaceholder = '留空表示不修改已配置的密钥'

/** 切换接入方式时清空另一方式的输入，防止提交时携带无关字段 */
function onAccessModeChange() {
  const f = agentForm.value
  if (f.accessMode === 'NATIVE') {
    f.externalUrl = ''
    f.apiBaseUrl = ''
    f.apiModel = ''
    f.apiHeaders = ''
    f.apiKey = ''
  } else if (f.accessMode === 'LINK') {
    f.apiBaseUrl = ''
    f.apiModel = ''
    f.apiHeaders = ''
    f.apiKey = ''
  }
}

/** API 协议切换：自定义协议不强制模型名，OpenAI 协议清空无意义的请求头 */
function onApiProtocolChange() {
  if (agentForm.value.apiProtocol === 'OPENAI') {
    agentForm.value.apiHeaders = ''
  }
}

function openAgentCreate() {
  Object.assign(agentForm.value, {
    name: '', domain: '会议全流程智能保障', group: '会议管理', form: '内容生成型',
    agentType: '通用智能体',
    owner: user.name || '', priority: 'P1', modelId: '', workflowId: '', description: '', hitl: false,
    accessMode: 'NATIVE', externalUrl: '', apiProtocol: 'OPENAI',
    apiBaseUrl: '', apiModel: '', apiHeaders: '', apiKey: ''
  })
  agentVisible.value = true
}

async function submitAgent(): Promise<boolean> {
  const name = agentForm.value.name.trim()
  if (!name) {
    Message.warning('请填写智能体名称')
    return false
  }
  const mode = agentForm.value.accessMode
  if (mode === 'LINK' && !agentForm.value.externalUrl.trim()) {
    Message.warning('链接接入需要填写接入链接')
    return false
  }
  if (mode === 'API' && !agentForm.value.apiBaseUrl.trim()) {
    Message.warning('API 接入需要填写接口地址')
    return false
  }
  if (mode === 'API' && agentForm.value.apiProtocol === 'CUSTOM' && !/^https?:\/\//i.test(agentForm.value.apiBaseUrl.trim())) {
    Message.warning('自定义协议需填写完整的 http(s) 请求地址')
    return false
  }
  try {
    await api.createAgent({
      name,
      domain: agentForm.value.domain.trim() || '其他',
      group: agentForm.value.group.trim() || '默认',
      form: agentForm.value.form,
      agentType: agentForm.value.agentType,
      owner: agentForm.value.owner.trim() || user.name || '开发者',
      priority: agentForm.value.priority,
      description: agentForm.value.description.trim() || '第三方接入智能体',
      hitl: agentForm.value.hitl,
      modelId: agentForm.value.modelId || undefined,
      workflowId: agentForm.value.workflowId || undefined,
      accessMode: mode,
      externalUrl: mode === 'LINK' ? agentForm.value.externalUrl.trim() : undefined,
      apiBaseUrl: mode === 'API' ? agentForm.value.apiBaseUrl.trim() : undefined,
      apiProtocol: mode === 'API' ? agentForm.value.apiProtocol : undefined,
      apiModel: mode === 'API' ? (agentForm.value.apiModel.trim() || undefined) : undefined,
      apiHeaders: mode === 'API' ? (agentForm.value.apiHeaders.trim() || undefined) : undefined,
      apiKey: mode === 'API' ? (agentForm.value.apiKey || undefined) : undefined
    })
    agentVisible.value = false
    Message.success('智能体已创建为草稿，请提交审核')
    await loadAll()
    return true
  } catch (e) {
    Message.error((e as Error).message || '创建失败')
    return false
  }
}

async function changeAgentStatus(agent: Agent, action: 'submit' | 'publish' | 'offline') {
  // 全量上线与工作台「全量发布」等价：发布前显式确认条件，避免灰度验证未完成就放量
  if (action === 'publish') {
    Modal.confirm({
      title: '全量上线',
      content: `确认将「${agent.name}」从灰度中转为已上线？前置条件：审批已通过并进入灰度；灰度试运行无阻断问题；人工确认待办事项已处理。发布后门户与控制台上线数量同步更新。`,
      okText: '全量上线',
      cancelText: '取消',
      onOk: () => applyAgentStatus(agent, action)
    })
    return
  }
  await applyAgentStatus(agent, action)
}

/** 实际调用状态流转接口并更新本地列表 */
async function applyAgentStatus(agent: Agent, action: 'submit' | 'publish' | 'offline') {
  try {
    const updated = await api.changeAgentStatus(agent.id, action)
    const index = agents.value.findIndex(a => a.id === agent.id)
    if (index >= 0) agents.value[index] = updated
    if (agentDetail.value?.id === agent.id) agentDetail.value = updated
    Message.success(`「${updated.name}」状态已更新为 ${updated.status}`)
  } catch (e) {
    Message.error((e as Error).message || '状态变更失败')
  }
}

/* ================= 智能体详情 ================= */
const agentDetailVisible = ref(false)
const agentDetail = ref<Agent | null>(null)
const agentVersions = ref<VersionItemView[]>([])
const agentDiffVisible = ref(false)
const agentDiff = ref<VersionDiffView | null>(null)
const agentRolling = ref(false)

async function openAgentDetail(agent: Agent) {
  try {
    const [detail, versions] = await Promise.all([
      api.getAgent(agent.id),
      api.agentVersions(agent.id).catch(() => [] as VersionItemView[])
    ])
    if (!detail) {
      Message.warning('智能体不存在')
      return
    }
    agentDetail.value = detail
    agentVersions.value = versions
    agentDetailVisible.value = true
  } catch (e) {
    Message.error((e as Error).message || '加载详情失败')
  }
}

/** 上一版本号：版本链按时间倒序 */
function previousAgentVersion(index: number): string {
  return index + 1 < agentVersions.value.length
    ? (agentVersions.value[index + 1]?.version || '')
    : ''
}

/** 版本对比：展示配置字段变化 */
async function compareAgentVersion(left: string, right: string) {
  const agent = agentDetail.value
  if (!agent) return
  try {
    agentDiff.value = await api.compareAgentVersions(agent.id, left, right)
    agentDiffVisible.value = true
  } catch (e) {
    Message.error((e as Error).message || '版本对比失败')
  }
}

/** 回滚：后端生成新版本并写审计，前端刷新详情与版本链 */
function rollbackAgentVersion(version: string) {
  const agent = agentDetail.value
  if (!agent) return
  Modal.confirm({
    title: '回滚智能体版本',
    content: `确认把「${agent.name}」回滚到 ${version}？系统会生成新版本并保留追溯链。`,
    okText: '回滚',
    cancelText: '取消',
    onOk: async () => {
      agentRolling.value = true
      try {
        const updated = await api.rollbackAgentVersion(agent.id, version)
        agentDetail.value = updated
        agentVersions.value = await api.agentVersions(agent.id)
        const index = agents.value.findIndex(a => a.id === agent.id)
        if (index >= 0) agents.value[index] = updated
        Message.success(`已回滚到 ${version}`)
      } catch (e) {
        Message.error((e as Error).message || '回滚失败')
      } finally {
        agentRolling.value = false
      }
    }
  })
}

/** Agent Card：暴露平台可执行的接入契约，不使用虚构外部地址 */
const agentCard = computed(() => {
  const a = agentDetail.value
  if (!a) return ''
  return JSON.stringify({
    id: a.id,
    name: a.name,
    version: a.version,
    status: a.status,
    domain: a.domain,
    group: a.group,
    form: a.form,
    capabilities: a.capabilities,
    inputModes: ['text'],
    outputModes: ['text'],
    modelId: a.modelId || null,
    workflowId: a.workflowId || null,
    hitlRequired: a.hitl,
    invocation: {
      type: 'PLATFORM_SESSION',
      endpoint: '/api/v1/chat/sessions',
      agentId: a.id
    },
    permissions: {
      visibleTo: a.visibleTo,
      usageScopes: a.usageScopes,
      manageScopes: a.manageScopes
    }
  }, null, 2)
})

/* ================= 展示辅助 ================= */
function serviceStatusClass(status: string) {
  if (status === '已上架') return 'success'
  if (status === '调试中') return 'warning'
  return ''
}

function healthClass(status?: string) {
  if (status === '健康') return 'success'
  if (status === '异常') return 'danger'
  return ''
}

function agentStatusClass(status: string) {
  if (status === '已上线') return 'success'
  if (status === '灰度中') return 'warning'
  if (status === '待审核') return 'primary'
  return ''
}

function prettyJson(value: unknown): string {
  if (typeof value === 'string') {
    try {
      return JSON.stringify(JSON.parse(value), null, 2)
    } catch {
      return value
    }
  }
  return JSON.stringify(value ?? {}, null, 2)
}
</script>

<style scoped>
.developer { max-width: 1440px; }
.panel { background: var(--panel-bg); border: 1px solid var(--line-2); border-radius: 12px; overflow: hidden; }
.panel-h { display: flex; align-items: center; justify-content: space-between; padding: 12px 16px; border-bottom: 1px solid var(--line-2); }
.panel-h b { font-size: 14px; }
.panel-b { padding: 16px; }
.mt16 { margin-top: 16px; }
.row { display: flex; align-items: center; }
.between { justify-content: space-between; }
.gap4 { gap: 4px; }
.gap8 { gap: 8px; }
.mb12 { margin-bottom: 12px; }
.ellipsis { max-width: 230px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.small { font-size: 12px; }
.muted { color: var(--ink-3); }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; }
.form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.ellipsis { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }

.guide-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.steps { display: flex; flex-direction: column; gap: 14px; }
.step { display: flex; gap: 12px; align-items: center; }
.step-no { width: 22px; height: 22px; flex-shrink: 0; border-radius: 50%; background: var(--brand-bg); color: var(--brand); font-size: 12px; font-weight: 700; display: grid; place-items: center; }
.sec-item { display: flex; gap: 8px; align-items: flex-start; padding: 7px 0; color: var(--ink-2); font-size: 12.5px; }
.sec-ic { color: #00b42a; margin-top: 2px; }
.spec-step { padding: 14px 0; border-bottom: 1px dashed var(--line-2); }
.spec-step:first-child { padding-top: 0; }
.spec-step:last-child { border-bottom: 0; padding-bottom: 0; }
.spec-head { display: flex; align-items: center; gap: 10px; margin-bottom: 6px; }
.spec-head b { font-size: 14px; font-weight: 600; }
.spec-done { margin-left: auto; font-weight: 400; }
.spec-desc { color: var(--ink-2); font-size: 12.5px; line-height: 1.7; padding-left: 32px; }
.spec-api { padding-left: 32px; margin-top: 5px; }
.spec-api code { background: var(--fill-1); border-radius: 5px; padding: 2px 7px; font-size: 11.5px; color: var(--brand); }
.spec-tip { padding-left: 32px; margin-top: 6px; font-size: 11.5px; color: var(--ink-3); }
.spec-tip::before { content: '提示：'; color: var(--brand); }
.spec-note { font-size: 12.5px; color: var(--ink-2); line-height: 1.7; margin: 10px 0 6px; }
.spec-note:first-child { margin-top: 0; }
.spec-code { background: var(--fill-1); border: 1px solid var(--line-2); border-radius: 8px; padding: 12px 14px; font-size: 12px; line-height: 1.65; overflow-x: auto; white-space: pre; margin: 0 0 4px; }
.code-list { display: flex; flex-direction: column; gap: 12px; }
.code-row { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.code-row code { background: var(--fill-1); border-radius: 6px; padding: 3px 8px; font-size: 12px; }

.drawer-title { display: flex; align-items: center; gap: 8px; }
.tool-list { display: flex; flex-direction: column; gap: 10px; max-height: 420px; overflow: auto; }
.dev-app-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 12px; }
.dev-app-card { padding: 14px 16px; display: flex; flex-direction: column; gap: 8px; }
.dev-app-card .card-title { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; text-align: center; padding-bottom: 10px; border-bottom: 1px solid var(--line-2); }
.dev-app-card .name { font-size: 19px; font-weight: 700; letter-spacing: 0.3px; }
.app-endpoint { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; text-align: center; }
.app-meta { border-top: 1px dashed var(--line-2); padding-top: 8px; }
.app-actions { flex-wrap: wrap; justify-content: center; }
.key-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 0; border-bottom: 1px dashed var(--line-2); }
.verify-box { margin-top: 16px; padding-top: 14px; border-top: 1px solid var(--line-2); }
.secret-text { margin-top: 6px; word-break: break-all; user-select: all; }
.scan-score { width: 64px; height: 64px; border-radius: 50%; display: flex; align-items: center; justify-content: center; font-size: 24px; font-weight: 700; color: #fff; }
.scan-score.ok { background: var(--success, #00b42a); }
.scan-score.warn { background: var(--warning, #ff7d00); }
.scan-item { padding: 8px 0; border-bottom: 1px dashed var(--line-2); display: flex; flex-direction: column; gap: 2px; }
.bill-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; }
.bill-item { background: var(--fill-1); border-radius: 8px; padding: 10px 12px; display: flex; flex-direction: column; gap: 4px; }
.bill-item span { font-size: 11px; color: var(--ink-3); }
.bill-item b { font-size: 18px; }
.version-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 8px 0; border-bottom: 1px dashed var(--line-2); }
.tool-item { border: 1px solid var(--line-2); border-radius: 10px; padding: 12px; }
.tool-name { font-weight: 700; }
.schema-preview { margin: 8px 0 0; padding: 8px 10px; background: var(--fill-1); border-radius: 6px; font-size: 11.5px; color: var(--ink-3); max-height: 110px; overflow: auto; }
.invoke-result { margin-top: 12px; padding: 12px; background: var(--fill-1); border-radius: 8px; font-size: 12px; max-height: 260px; overflow: auto; white-space: pre-wrap; word-break: break-all; }
.detail-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.detail-grid > div { display: flex; flex-direction: column; gap: 4px; background: var(--fill-1); border-radius: 8px; padding: 10px 12px; }
.detail-grid .muted { font-size: 11.5px; }
.chips { display: flex; flex-wrap: wrap; gap: 6px; }
.input-row { display: flex; align-items: center; gap: 8px; padding: 6px 0; flex-wrap: wrap; }
.agent-card { margin: 0; padding: 12px; background: var(--fill-1); border-radius: 8px; font-size: 11.5px; line-height: 1.6; white-space: pre-wrap; word-break: break-all; }
@media (max-width: 1100px) {
  .guide-grid { grid-template-columns: 1fr; }
  .form-grid { grid-template-columns: 1fr; }
}
</style>
