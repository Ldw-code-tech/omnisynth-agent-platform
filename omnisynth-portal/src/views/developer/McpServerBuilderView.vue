<template>
  <div class="builder">
    <div class="page-head">
      <div>
        <h1>MCP Server 构建器</h1>
      </div>
      <div class="acts">
        <a-button @click="newProject"><template #icon><icon-plus /></template>新建项目</a-button>
        <a-button :loading="loading" @click="refreshList"><template #icon><icon-refresh /></template>刷新</a-button>
      </div>
    </div>

    <div class="layout">
      <!-- 左侧：项目列表 -->
      <div class="panel side">
        <div class="panel-h">
          <b>项目列表</b>
          <span class="small muted">{{ projects.length }} 个</span>
        </div>
        <div class="panel-b tight side-list">
          <a-spin :loading="loading" style="width: 100%">
            <div v-if="!projects.length && !loading" class="empty-box">暂无项目，点击「新建项目」开始</div>
            <div
              v-for="p in projects"
              :key="p.id"
              class="proj-item"
              :class="{ active: p.id === currentId }"
              @click="selectProject(p.id)"
            >
              <div class="row between gap8">
                <span class="proj-name">{{ p.name }}</span>
                <a-popconfirm content="确认删除该项目？" type="warning" @ok="removeProject(p.id)">
                  <a-link status="danger" @click.stop><icon-delete /></a-link>
                </a-popconfirm>
              </div>
              <div class="row gap6 mt8 wrap">
                <span class="chip">{{ p.language }}</span>
                <span class="chip">{{ p.transport }}</span>
                <span class="chip" :class="statusClass(p.status)"><span class="dot"></span>{{ p.status }}</span>
              </div>
              <div class="tbl-sub mt8">{{ fmtTime(p.updatedAt) }} · {{ p.owner }}</div>
              <!-- 评测运营导入评估集需要项目 ID，这里直接可复制，省掉人工翻查 -->
              <div class="proj-id mt8" @click.stop="copyProjectId(p.id)" title="复制项目 ID">
                <span class="mono">{{ p.id }}</span>
                <icon-copy />
              </div>
            </div>
          </a-spin>
        </div>
      </div>

      <!-- 右侧：工作区 -->
      <div class="panel workspace">
        <div v-if="!current && !creating" class="empty-box">请选择左侧项目，或新建一个 MCP Server 项目</div>
        <template v-else>
          <div class="panel-h">
            <b>{{ current?.name || form.name || '新建项目' }}</b>
            <span class="row gap6">
              <span class="chip">{{ current?.language || form.language }}</span>
              <span class="chip">{{ current?.transport || form.transport }}</span>
              <span v-if="current" class="chip" :class="statusClass(current.status)"><span class="dot"></span>{{ current.status }}</span>
              <span v-else class="chip"><span class="dot"></span>未保存</span>
              <span v-if="current?.registeredServiceId" class="chip cyan">服务 ID {{ current.registeredServiceId }}</span>
            </span>
          </div>

          <a-tabs v-model:active-key="activeTab" type="rounded" class="ws-tabs">
            <!-- ① 工具定义 -->
            <a-tab-pane key="define" title="① 工具定义">
              <a-form :model="form" layout="vertical">
                <div class="grid2">
                  <a-form-item label="项目名称" required>
                    <a-input v-model="form.name" placeholder="例如：合同检索服务构建" allow-clear />
                  </a-form-item>
                  <a-form-item label="Server 名称">
                    <a-input v-model="form.serverName" placeholder="例如：contract-search（用作包名与注册名）" allow-clear />
                  </a-form-item>
                </div>
                <div class="grid2">
                  <a-form-item label="语言模板">
                    <a-radio-group v-model="form.language">
                      <a-radio value="TypeScript">TypeScript</a-radio>
                      <a-radio value="Python">Python</a-radio>
                    </a-radio-group>
                  </a-form-item>
                  <a-form-item label="传输协议">
                    <a-radio-group v-model="form.transport">
                      <a-radio value="stdio">stdio</a-radio>
                      <a-radio value="Streamable HTTP">Streamable HTTP</a-radio>
                    </a-radio-group>
                  </a-form-item>
                </div>
                <a-form-item label="描述">
                  <a-textarea v-model="form.description" placeholder="说明该 MCP Server 的业务定位与工具范围" :auto-size="{ minRows: 2, maxRows: 4 }" />
                </a-form-item>
              </a-form>

              <div class="row between mt12 mb8">
                <b class="small">工具定义（{{ tools.length }} 个）</b>
                <a-button size="small" type="outline" @click="addTool"><template #icon><icon-plus /></template>新增工具</a-button>
              </div>
              <div v-if="!tools.length" class="empty-box">暂无工具，请新增至少一个工具定义</div>
              <div v-for="(tool, index) in tools" :key="index" class="tool-card">
                <div class="row between mb8">
                  <b class="small mono">{{ tool.name || `工具 ${index + 1}` }}</b>
                  <a-popconfirm content="确认删除该工具？" type="warning" @ok="removeTool(index)">
                    <a-link status="danger"><icon-delete /></a-link>
                  </a-popconfirm>
                </div>
                <div class="grid2">
                  <a-form-item label="工具名 name" required>
                    <a-input v-model="tool.name" placeholder="snake_case，例如 search_contract" allow-clear />
                  </a-form-item>
                  <a-form-item label="标题 title">
                    <a-input v-model="tool.title" placeholder="例如：检索合同文档" allow-clear />
                  </a-form-item>
                </div>
                <a-form-item label="描述 description">
                  <a-textarea v-model="tool.description" placeholder="给模型看的用途说明，建议包含适用场景与返回内容" :auto-size="{ minRows: 2, maxRows: 4 }" />
                </a-form-item>
                <div class="grid2">
                  <a-form-item label="输入 Schema（JSON）">
                    <a-textarea v-model="tool.inputSchema" class="mono-area" :auto-size="{ minRows: 4, maxRows: 10 }" />
                  </a-form-item>
                  <a-form-item label="输出 Schema（JSON）">
                    <a-textarea v-model="tool.outputSchema" class="mono-area" :auto-size="{ minRows: 4, maxRows: 10 }" />
                  </a-form-item>
                </div>
                <a-form-item label="调用示例 exampleJson">
                  <a-textarea v-model="tool.exampleJson" class="mono-area" :auto-size="{ minRows: 3, maxRows: 8 }" />
                </a-form-item>
                <div class="row gap16 wrap sw-row">
                  <span class="sw-item"><a-switch v-model="tool.readOnly" size="small" /> 只读 readOnly</span>
                  <span class="sw-item"><a-switch v-model="tool.destructive" size="small" /> 破坏性 destructive</span>
                  <span class="sw-item"><a-switch v-model="tool.idempotent" size="small" /> 幂等 idempotent</span>
                  <span class="sw-item"><a-switch v-model="tool.openWorld" size="small" /> 开放世界 openWorld</span>
                  <span class="sw-item"><a-switch v-model="tool.paginated" size="small" /> 分页 paginated</span>
                </div>
              </div>

              <div class="row mt16">
                <a-button type="primary" :loading="saving" @click="saveProject">
                  {{ currentId ? '保存修改' : '创建项目' }}
                </a-button>
                <span class="small muted ml12">保存后方可进行评审、生成与注册</span>
              </div>
            </a-tab-pane>

            <!-- ② 质量评审 -->
            <a-tab-pane key="review" title="② 质量评审">
              <div class="row between mb12">
                <span class="small muted">评审逻辑全部由后端执行，前端只展示结果，不自造规则</span>
                <a-button type="primary" :loading="reviewing" @click="runReview">开始评审</a-button>
              </div>
              <template v-if="review">
                <div class="score-row">
                  <div class="score-num" :class="review.passed ? 'pass' : 'fail'">{{ review.score }}</div>
                  <div class="score-side">
                    <span class="chip" :class="review.passed ? 'success' : 'danger'">
                      <span class="dot"></span>{{ review.passed ? '评审通过' : '评审未通过' }}
                    </span>
                    <div class="small muted mt8">共 {{ review.issues.length }} 条问题</div>
                  </div>
                </div>
                <a-table
                  :data="review.issues"
                  :pagination="false"
                  row-key="code"
                  :scroll="{ x: 720 }"
                  size="small"
                >
                  <template #columns>
                    <a-table-column title="等级" :width="90">
                      <template #cell="{ record }">
                        <a-tag :color="issueColor(record.level)">{{ record.level }}</a-tag>
                      </template>
                    </a-table-column>
                    <a-table-column title="工具" :width="160">
                      <template #cell="{ record }">
                        <span class="mono">{{ record.tool || '—' }}</span>
                      </template>
                    </a-table-column>
                    <a-table-column title="问题" data-index="message" :width="240" />
                    <a-table-column title="改进建议" data-index="suggestion" />
                  </template>
                </a-table>
              </template>
              <div v-else class="empty-box">尚未评审，点击「开始评审」获取评分与改进建议</div>
            </a-tab-pane>

            <!-- ③ 代码生成 -->
            <a-tab-pane key="generate" title="③ 代码生成">
              <div class="row between mb12">
                <span class="small muted">根据工具定义生成 {{ current?.language }} 脚手架代码</span>
                <a-button
                  type="primary"
                  :loading="generating"
                  :disabled="review ? !review.passed : false"
                  @click="runGenerate"
                >生成代码</a-button>
              </div>
              <template v-if="generated">
                <div class="row gap8 wrap mb12">
                  <span
                    v-for="(f, i) in generated.files"
                    :key="f.path"
                    class="chip file-chip"
                    :class="{ primary: i === selectedFileIndex }"
                    @click="selectedFileIndex = i"
                  >{{ f.path }}</span>
                </div>
                <div class="row between mb8">
                  <b class="small mono">{{ currentFile?.path || '' }}</b>
                  <div class="row gap8">
                    <a-button size="small" :disabled="!currentFile" @click="downloadFile(currentFile)">下载当前文件</a-button>
                    <a-button size="small" type="primary" @click="downloadBundle">全部打包下载</a-button>
                  </div>
                </div>
                <pre class="code-block">{{ currentFile?.content || '' }}</pre>
              </template>
              <div v-else class="empty-box">尚未生成代码，建议先通过评审再生成</div>
            </a-tab-pane>

            <!-- ④ 评估集与注册 -->
            <a-tab-pane key="register" title="④ 评估集与注册">
              <div class="row between mb12">
                <span class="small muted">生成 10 组 qa_pair 评估集与 XML，用于上线前只读调用验证</span>
                <a-button type="primary" :loading="evaluating" @click="runEvaluation">生成评估集</a-button>
              </div>
              <template v-if="evaluation">
                <a-alert type="info" class="mb12">{{ evaluation.notice }}</a-alert>
                <a-table
                  :data="evaluation.pairs"
                  :pagination="false"
                  :scroll="{ x: 640 }"
                  size="small"
                >
                  <template #columns>
                    <a-table-column title="#" :width="56">
                      <template #cell="{ rowIndex }">{{ rowIndex + 1 }}</template>
                    </a-table-column>
                    <a-table-column title="问题" data-index="question" />
                    <a-table-column title="待验证答案" :width="200">
                      <template #cell>
                        <a-tag color="orange">TODO：需只读调用验证</a-tag>
                      </template>
                    </a-table-column>
                  </template>
                </a-table>
                <div class="row between mt16 mb8">
                  <b class="small">评估集 XML 预览</b>
                  <a-button size="small" @click="downloadXml">下载 evaluation.xml</a-button>
                </div>
                <pre class="code-block xml-block">{{ evaluation.xml }}</pre>
              </template>

              <a-divider />
              <div class="row between mb12">
                <b>注册到 MCP 网关</b>
                <span v-if="isRegistered" class="chip success">
                  <span class="dot"></span>已注册 · 服务 ID {{ current?.registeredServiceId }}
                </span>
              </div>
              <a-alert type="warning" class="mb12">注册前需通过质量评审（评分达标且无「错误」级问题），后端将再次校验并拒绝不合规注册；端点必须为 http:// 或 https:// 真实地址，禁止 mock://。</a-alert>
              <a-form :model="regForm" layout="vertical" :disabled="isRegistered">
                <div class="grid2">
                  <a-form-item label="服务端端点" required>
                    <a-input v-model="regForm.endpoint" placeholder="http(s)://host:port/mcp，禁止 mock://" allow-clear />
                  </a-form-item>
                  <a-form-item label="鉴权方式">
                    <a-select v-model="regForm.auth">
                      <a-option value="API Key">API Key</a-option>
                      <a-option value="OAuth2">OAuth2</a-option>
                      <a-option value="mTLS">mTLS</a-option>
                    </a-select>
                  </a-form-item>
                </div>
                <a-form-item label="密钥引用 secretRef（可选）">
                  <a-input v-model="regForm.secretRef" placeholder="env:OMNI_MCP_XXX（由密钥中心托管，页面不保存明文）" allow-clear />
                </a-form-item>
              </a-form>
              <a-button
                type="primary"
                long
                :loading="registering"
                :disabled="isRegistered"
                @click="submitRegister"
              >
                {{ isRegistered ? '已注册，不可重复提交' : '注册到 MCP 网关' }}
              </a-button>
            </a-tab-pane>
          </a-tabs>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / MCP Server 构建器
 * 页面职责：把 mcp-builder 方法论产品化为四步工作流——
 * ① 定义工具（含 JSON Schema 与 annotations）→ ② 后端质量评审 → ③ 生成 TS/Python 脚手架
 * → ④ 生成评估集 XML 并一键注册到 MCP 网关。
 * 数据来源：全部来自后端 /api/v1/mcp/builder 真实接口，不写 Mock 与定时模拟；
 * 评审规则、脚手架内容、评估集均以后端返回为准，前端只做展示与格式校验。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconCopy, IconDelete, IconPlus, IconRefresh } from '@arco-design/web-vue/es/icon'
import {
  createBuilderProject,
  deleteBuilderProject,
  generateBuilderEvaluation,
  generateBuilderProject,
  getBuilderProject,
  listBuilderProjects,
  registerBuilderProject,
  reviewBuilderProject,
  updateBuilderProject
} from '@/api/mcpBuilder'
import type {
  McpBuilderEvaluationResult,
  McpBuilderGeneratedFile,
  McpBuilderGenerateResult,
  McpBuilderProject,
  McpBuilderProjectRequest,
  McpBuilderReviewResult,
  McpToolDefinition
} from '@/types'

/** 工具编辑草稿：annotations 用 boolean 便于开关绑定，提交时转回 boolean|null 契约 */
interface ToolDraft {
  name: string
  title: string
  description: string
  inputSchema: string
  outputSchema: string
  exampleJson: string
  readOnly: boolean
  destructive: boolean
  idempotent: boolean
  openWorld: boolean
  paginated: boolean
}

/* ---------------- 状态 ---------------- */
const projects = ref<McpBuilderProject[]>([])
const loading = ref(false)
const currentId = ref<string | null>(null)
const current = ref<McpBuilderProject | null>(null)
/** 新建草稿态：尚无后端项目，但需要展示工作区与四步标签 */
const creating = ref(false)
const activeTab = ref<string>('define')

// 项目表单
const form = reactive({
  name: '',
  serverName: '',
  language: 'TypeScript' as 'TypeScript' | 'Python',
  transport: 'stdio' as 'stdio' | 'Streamable HTTP',
  description: ''
})
const tools = ref<ToolDraft[]>([])
const saving = ref(false)

// 评审 / 生成 / 评估结果（切换项目时清空，避免残留上一个项目的结果）
const review = ref<McpBuilderReviewResult | null>(null)
const reviewing = ref(false)
const generated = ref<McpBuilderGenerateResult | null>(null)
const generating = ref(false)
const selectedFileIndex = ref(0)
const evaluation = ref<McpBuilderEvaluationResult | null>(null)
const evaluating = ref(false)

// 注册表单
const regForm = reactive({ endpoint: '', auth: 'API Key', secretRef: '' })
const registering = ref(false)

/* ---------------- 工具草稿 ---------------- */
/** 新工具默认模板：object + properties + required 的 JSON Schema 文本 */
function defaultTool(): ToolDraft {
  return {
    name: '',
    title: '',
    description: '',
    inputSchema: JSON.stringify(
      { type: 'object', properties: { id: { type: 'string', description: '示例参数' } }, required: ['id'] },
      null,
      2
    ),
    outputSchema: JSON.stringify(
      { type: 'object', properties: { result: { type: 'string', description: '示例返回' } } },
      null,
      2
    ),
    exampleJson: JSON.stringify({ id: 'example-001' }, null, 2),
    readOnly: true,
    destructive: false,
    idempotent: true,
    openWorld: false,
    paginated: false
  }
}

function addTool() {
  tools.value.push(defaultTool())
}

function removeTool(index: number) {
  tools.value.splice(index, 1)
}

/** 项目 ↔ 草稿互转：annotations 的 null 在编辑态按 false 处理 */
function toDrafts(defs: McpToolDefinition[]): ToolDraft[] {
  return defs.map((d) => ({
    name: d.name,
    // 后端 title/description 可空，编辑态统一收敛为空串
    title: d.title ?? '',
    description: d.description ?? '',
    inputSchema: d.inputSchema,
    outputSchema: d.outputSchema,
    exampleJson: d.exampleJson,
    readOnly: d.readOnly === true,
    destructive: d.destructive === true,
    idempotent: d.idempotent === true,
    openWorld: d.openWorld === true,
    paginated: d.paginated === true
  }))
}

function toDefinitions(): McpToolDefinition[] {
  return tools.value.map((t) => ({
    name: t.name.trim(),
    title: t.title.trim(),
    description: t.description,
    inputSchema: t.inputSchema.trim(),
    outputSchema: t.outputSchema.trim(),
    exampleJson: t.exampleJson.trim(),
    readOnly: t.readOnly,
    destructive: t.destructive,
    idempotent: t.idempotent,
    openWorld: t.openWorld,
    paginated: t.paginated
  }))
}

/** 提交前校验 JSON 文本：只做语法校验，语义由后端评审 */
function validateJson(): string | null {
  const fields: { key: 'inputSchema' | 'outputSchema' | 'exampleJson'; label: string }[] = [
    { key: 'inputSchema', label: '输入 Schema' },
    { key: 'outputSchema', label: '输出 Schema' },
    { key: 'exampleJson', label: '调用示例' }
  ]
  for (let i = 0; i < tools.value.length; i++) {
    const tool = tools.value[i]
    if (!tool) continue
    if (!tool.name.trim()) return `第 ${i + 1} 个工具缺少 name`
    for (const f of fields) {
      const text = tool[f.key]
      if (!text || !text.trim()) continue
      try {
        JSON.parse(text)
      } catch {
        return `工具「${tool.name || `工具 ${i + 1}`}」的${f.label}不是合法 JSON`
      }
    }
  }
  return null
}

/* ---------------- 项目列表与选择 ---------------- */
async function refreshList() {
  loading.value = true
  try {
    projects.value = await listBuilderProjects()
  } catch (e) {
    Message.error((e as Error).message || '项目列表加载失败')
  } finally {
    loading.value = false
  }
}

async function selectProject(id: string) {
  try {
    const project = await getBuilderProject(id)
    applyProject(project)
  } catch (e) {
    Message.error((e as Error).message || '项目详情加载失败')
  }
}

/** 把项目详情回填到表单与工作区，并清空派生结果 */
function applyProject(project: McpBuilderProject) {
  creating.value = false
  currentId.value = project.id
  current.value = project
  form.name = project.name
  // 后端 serverName/description 可空，回填时收敛为空串
  form.serverName = project.serverName ?? ''
  form.language = project.language === 'Python' ? 'Python' : 'TypeScript'
  form.transport = project.transport === 'Streamable HTTP' ? 'Streamable HTTP' : 'stdio'
  form.description = project.description ?? ''
  tools.value = toDrafts(project.tools || [])
  review.value = null
  generated.value = null
  selectedFileIndex.value = 0
  evaluation.value = null
  regForm.endpoint = ''
  regForm.secretRef = ''
  regForm.auth = 'API Key'
  activeTab.value = 'define'
}

function newProject() {
  creating.value = true
  currentId.value = null
  current.value = null
  form.name = ''
  form.serverName = ''
  form.language = 'TypeScript'
  form.transport = 'stdio'
  form.description = ''
  tools.value = []
  review.value = null
  generated.value = null
  selectedFileIndex.value = 0
  evaluation.value = null
  regForm.endpoint = ''
  regForm.secretRef = ''
  regForm.auth = 'API Key'
  activeTab.value = 'define'
}

async function removeProject(id: string) {
  try {
    projects.value = await deleteBuilderProject(id)
    if (currentId.value === id) newProject()
    Message.success('项目已删除')
  } catch (e) {
    Message.error((e as Error).message || '项目删除失败')
  }
}

/** 复制项目 ID：评测运营的「从 MCP 评估集导入」需要粘贴这个值 */
async function copyProjectId(id: string) {
  try {
    await navigator.clipboard.writeText(id)
    Message.success('项目 ID 已复制，可粘贴到评测运营的评估集导入')
  } catch {
    Message.warning(`复制失败，请手动复制：${id}`)
  }
}

/* ---------------- 保存项目 ---------------- */
async function saveProject() {
  const name = form.name.trim()
  if (!name) {
    Message.warning('请填写项目名称')
    return
  }
  if (!tools.value.length) {
    Message.warning('请至少定义一个工具')
    return
  }
  const jsonError = validateJson()
  if (jsonError) {
    Message.warning(`${jsonError}，请修正后再保存`)
    return
  }
  const payload: McpBuilderProjectRequest = {
    name,
    serverName: form.serverName.trim() || undefined,
    language: form.language,
    transport: form.transport,
    description: form.description.trim() || undefined,
    tools: toDefinitions()
  }
  saving.value = true
  const isCreate = !currentId.value
  try {
    const saved = currentId.value
      ? await updateBuilderProject(currentId.value, payload)
      : await createBuilderProject(payload)
    creating.value = false
    currentId.value = saved.id
    current.value = saved
    form.name = saved.name
    form.serverName = saved.serverName ?? ''
    Message.success(isCreate ? '项目已创建' : '项目已保存')
    await refreshList()
    // 刷新列表后回填最新状态，避免本地对象与后端状态漂移
    const latest = projects.value.find((p) => p.id === saved.id)
    if (latest) current.value = latest
  } catch (e) {
    Message.error((e as Error).message || '项目保存失败')
  } finally {
    saving.value = false
  }
}

/** 未保存的项目不能进入评审/生成/评估环节 */
function requireSaved(): string | null {
  if (!currentId.value) {
    Message.warning('请先在「工具定义」保存项目')
    return null
  }
  return currentId.value
}

/* ---------------- ② 质量评审 ---------------- */
async function runReview() {
  const id = requireSaved()
  if (!id) return
  reviewing.value = true
  try {
    review.value = await reviewBuilderProject(id)
    if (review.value.passed) Message.success(`评审通过，得分 ${review.value.score}`)
    else Message.warning(`评审未通过，得分 ${review.value.score}，请根据建议修改`)
  } catch (e) {
    Message.error((e as Error).message || '评审失败')
  } finally {
    reviewing.value = false
  }
}

/* ---------------- ③ 代码生成 ---------------- */
const currentFile = computed<McpBuilderGeneratedFile | undefined>(() =>
  generated.value ? generated.value.files[selectedFileIndex.value] : undefined
)

/** 当前项目是否已注册（注册表单与按钮的禁用依据） */
const isRegistered = computed(() => current.value?.status === '已注册')

async function runGenerate() {
  const id = requireSaved()
  if (!id) return
  generating.value = true
  try {
    generated.value = await generateBuilderProject(id)
    selectedFileIndex.value = 0
    Message.success(`已生成 ${generated.value.files.length} 个文件`)
  } catch (e) {
    Message.error((e as Error).message || '代码生成失败')
  } finally {
    generating.value = false
  }
}

/** 通用文本下载：Blob + a.download + revokeObjectURL */
function downloadText(fileName: string, content: string) {
  const blob = new Blob([content], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  link.click()
  URL.revokeObjectURL(url)
}

function downloadFile(file: McpBuilderGeneratedFile | undefined) {
  if (!file) return
  downloadText(file.path.split('/').pop() || file.path, file.content)
}

/** 全部打包：单个汇总文本文件，文件之间用清晰分隔注释隔开 */
function downloadBundle() {
  const gen = generated.value
  if (!gen || !gen.files.length) {
    Message.warning('暂无可下载的生成文件')
    return
  }
  const title = `# MCP Server Scaffold (${current.value?.language || gen.language} · ${gen.transport})`
  const body = gen.files
    .map((f) => `${title}\n# ===== File: ${f.path} =====\n\n${f.content}`)
    .join('\n\n')
  const server = (current.value?.serverName || 'mcp-server').replace(/[^\w.-]/g, '-')
  downloadText(`${server}-scaffold.txt`, body)
  Message.success(`已打包 ${gen.files.length} 个文件`)
}

/* ---------------- ④ 评估集与注册 ---------------- */
async function runEvaluation() {
  const id = requireSaved()
  if (!id) return
  evaluating.value = true
  try {
    evaluation.value = await generateBuilderEvaluation(id)
    Message.success('评估集已生成，请在上线前完成只读调用验证')
  } catch (e) {
    Message.error((e as Error).message || '评估集生成失败')
  } finally {
    evaluating.value = false
  }
}

function downloadXml() {
  if (!evaluation.value?.xml) {
    Message.warning('请先生成评估集')
    return
  }
  downloadText('evaluation.xml', evaluation.value.xml)
}

async function submitRegister() {
  const id = requireSaved()
  if (!id) return
  const endpoint = regForm.endpoint.trim()
  if (!endpoint) {
    Message.warning('请填写服务端端点')
    return
  }
  if (!/^https?:\/\//.test(endpoint)) {
    Message.warning('端点必须以 http:// 或 https:// 开头，禁止 mock://')
    return
  }
  registering.value = true
  try {
    const res = await registerBuilderProject(id, {
      endpoint,
      auth: (regForm.auth as 'OAuth2' | 'API Key' | 'mTLS') || undefined,
      secretRef: regForm.secretRef.trim() || undefined
    })
    Message.success(`注册成功：服务 ID ${res.serviceId}，共 ${res.toolCount} 个工具`)
    // 注册后以服务端状态为准：回读项目详情并刷新列表
    const project = await getBuilderProject(id)
    current.value = project
    regForm.endpoint = ''
    regForm.secretRef = ''
    await refreshList()
  } catch (e) {
    Message.error((e as Error).message || '注册失败')
  } finally {
    registering.value = false
  }
}

/* ---------------- 展示辅助 ---------------- */
function statusClass(status: string): string {
  if (status === '已注册') return 'success'
  if (status === '已生成') return 'warning'
  if (status === '已评审') return 'primary'
  return ''
}

function issueColor(level: string): string {
  if (level === '错误') return 'red'
  if (level === '警告') return 'orange'
  return 'blue'
}

function fmtTime(time?: string): string {
  return time ? time.slice(0, 19).replace('T', ' ') : ''
}

onMounted(refreshList)
</script>

<style scoped>
.builder {
  min-width: 960px;
}
.layout {
  display: grid;
  grid-template-columns: 280px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.side-list {
  min-height: 320px;
  max-height: 640px;
  overflow: auto;
}
.proj-item {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
  cursor: pointer;
  transition: border-color 0.15s;
}
.proj-item:hover {
  border-color: var(--brand);
}
.proj-id {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 10.5px;
  color: var(--ink-3);
  overflow: hidden;
}
.proj-id .mono {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.proj-id:hover {
  color: var(--brand);
}
.proj-item.active {
  border-color: var(--brand);
  background: var(--brand-bg);
}
.proj-name {
  font-weight: 600;
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.workspace {
  min-height: 480px;
}
.ws-tabs {
  padding: 0 16px 16px;
}
.grid2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 12px;
}
.tool-card {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 12px 14px;
  margin-bottom: 12px;
}
.mono-area :deep(textarea) {
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
  font-size: 11.5px;
}
.sw-row {
  padding-top: 4px;
}
.sw-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--ink-2);
}
.ml12 {
  margin-left: 12px;
}
.score-row {
  display: flex;
  align-items: center;
  gap: 20px;
  margin-bottom: 16px;
}
.score-num {
  font-size: 44px;
  font-weight: 700;
  letter-spacing: -1px;
  font-variant-numeric: tabular-nums;
}
.score-num.pass {
  color: var(--success);
}
.score-num.fail {
  color: var(--danger);
}
.file-chip {
  cursor: pointer;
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
  max-height: 360px;
  overflow: auto;
}
.xml-block {
  max-height: 300px;
}
@media (max-width: 1200px) {
  .layout {
    grid-template-columns: 1fr;
  }
}
</style>
