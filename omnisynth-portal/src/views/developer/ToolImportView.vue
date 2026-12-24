<template>
  <div class="tool-import">
    <div class="page-head">
      <div>
        <h1>工具导入</h1>
        <div class="small muted mt6">
          从公开仓库识别可调用的 MCP 工具：粘贴地址 → 大模型解析候选工具 → 勾选确认 → 自动注册服务并登记工具
        </div>
      </div>
      <div class="acts">
        <a-button @click="router.push('/developer')">
          <template #icon><icon-link /></template>前往 MCP 服务
        </a-button>
      </div>
    </div>

    <!-- 第一步：粘贴仓库链接，后端抓取关键文件并由大模型解析候选工具 -->
    <div class="panel">
      <div class="panel-h">
        <b>导入仓库</b>
        <span class="small muted">支持 GitHub / Gitee / GitLab 及其他开放仓库地址 · 仅允许公网 http/https 链接</span>
      </div>
      <div class="row gap8 stretch">
        <a-input
          v-model="repoUrl"
          placeholder="例如：https://github.com/{owner}/{repo} 或 https://gitee.com/{owner}/{repo}"
          allow-clear
          :disabled="parsing"
          @press-enter="startParse"
        />
        <a-button type="primary" :loading="parsing" :disabled="!repoUrl.trim()" @click="startParse">
          <template #icon><icon-search /></template>{{ parsing ? '解析中…' : '解析仓库' }}
        </a-button>
      </div>
      <div class="notice mt8">
        <icon-info-circle />
        解析过程自动抓取 README、构建清单与工具源码，由平台大模型提取 MCP 工具定义；
        大模型不可用时自动降级为启发式解析，两种方式都不会虚构工具。
      </div>
    </div>

    <!-- 第二步：解析结果与候选工具确认 -->
    <div v-if="result" class="panel">
      <div class="panel-h">
        <b>解析结果</b>
        <span class="chip" :class="result.parseMode === '大模型' ? 'primary' : 'warning'">
          {{ result.parseMode }}
        </span>
      </div>
      <div class="row gap6 wrap mb12">
        <span class="chip">{{ repoTypeLabel(result.repoType) }}</span>
        <span class="chip mono">{{ result.owner }}/{{ result.repo }}</span>
        <span v-if="result.branch" class="chip">{{ result.branch }}</span>
        <span class="chip">{{ result.filesAnalyzed }} 个文件</span>
        <a-link v-if="result.repoUrl" :href="result.repoUrl" target="_blank">查看仓库</a-link>
      </div>
      <p class="summary">{{ result.summary }}</p>

      <!-- 候选工具卡片：勾选要导入的工具，名称/描述/示例可编辑 -->
      <div class="tool-grid">
        <div v-for="(t, i) in result.tools" :key="i" class="tool-card" :class="{ off: !t.selected }">
          <div class="row between gap8">
            <a-checkbox v-model="t.selected">导入该工具</a-checkbox>
            <span class="chip small">{{ t.source }}</span>
          </div>
          <div class="grid2 mt8">
            <a-form-item label="工具名">
              <a-input v-model="t.name" allow-clear />
            </a-form-item>
            <a-form-item label="请求方法">
              <a-select v-model="t.method">
                <a-option value="GET">GET</a-option>
                <a-option value="POST">POST</a-option>
              </a-select>
            </a-form-item>
          </div>
          <a-form-item label="描述">
            <a-input v-model="t.description" allow-clear />
          </a-form-item>
          <a-form-item label="示例参数（JSON）">
            <a-textarea v-model="t.sample" :auto-size="{ minRows: 2, maxRows: 5 }" class="mono" />
          </a-form-item>
        </div>
      </div>
      <div v-if="!result.tools.length" class="small muted">
        未解析到工具定义，请确认仓库包含 README 工具清单或工具注册源码后重试。
      </div>

      <!-- 确认入库：目标服务配置，端点必须为真实 http(s) 地址 -->
      <div class="confirm-box mt16">
        <div class="panel-h"><b>确认导入到 MCP 网关</b></div>
        <a-form :model="cfgForm" layout="vertical">
          <div class="grid3">
            <a-form-item label="服务名称" required>
              <a-input v-model="cfgForm.serviceName" allow-clear placeholder="例如：wecom-tools-mcp" />
            </a-form-item>
            <a-form-item label="服务端点" required>
              <a-input v-model="cfgForm.endpoint" allow-clear placeholder="https://…" />
            </a-form-item>
            <a-form-item label="所属系统">
              <a-select v-model="cfgForm.system">
                <a-option v-for="s in SYSTEMS" :key="s" :value="s">{{ s }}</a-option>
              </a-select>
            </a-form-item>
          </div>
          <div class="grid3">
            <a-form-item label="传输协议">
              <a-select v-model="cfgForm.transport">
                <a-option v-for="t in TRANSPORTS" :key="t" :value="t">{{ t }}</a-option>
              </a-select>
            </a-form-item>
            <a-form-item label="鉴权方式">
              <a-select v-model="cfgForm.auth">
                <a-option v-for="a in AUTHS" :key="a" :value="a">{{ a }}</a-option>
              </a-select>
            </a-form-item>
            <a-form-item label="凭证引用（secretRef，选填）">
              <a-input v-model="cfgForm.secretRef" allow-clear placeholder="密钥中心凭证引用，页面不保存明文密钥" />
            </a-form-item>
          </div>
          <a-form-item label="服务描述">
            <a-input v-model="cfgForm.description" allow-clear />
          </a-form-item>
        </a-form>
        <div class="notice warn">
          <icon-exclamation-circle />
          确认后走真实注册链路：先注册 MCP 服务，再逐个登记工具；端点禁止使用模拟地址。
        </div>
        <div class="row gap8">
          <a-button
            type="primary"
            :loading="importing"
            :disabled="selectedCount === 0 || !cfgForm.serviceName.trim() || !cfgForm.endpoint.trim()"
            @click="submitImport"
          >
            导入 {{ selectedCount }} 个工具
          </a-button>
          <a-button :disabled="importing" @click="resetAll">重新解析</a-button>
        </div>
      </div>
    </div>

    <!-- 导入历史：解析与导入全程留痕，可追溯 -->
    <div class="panel">
      <div class="panel-h">
        <b>导入历史</b>
        <span class="small muted">解析失败的任务同样留痕，便于排查仓库可见性与文档完整性</span>
      </div>
      <a-table :data="jobs" :loading="jobsLoading" :pagination="{ pageSize: 8 }" row-key="id">
        <template #columns>
          <a-table-column title="仓库" :width="260">
            <template #cell="{ record }">
              <div class="tbl-title mono">{{ record.repo || record.repoUrl }}</div>
              <div class="tbl-sub">{{ repoTypeLabel(record.repoType) }}<span v-if="record.branch"> · {{ record.branch }}</span></div>
            </template>
          </a-table-column>
          <a-table-column title="状态" :width="100">
            <template #cell="{ record }">
              <span class="chip" :class="jobStatusClass(record.status)">
                <span class="dot"></span>{{ record.status }}
              </span>
            </template>
          </a-table-column>
          <a-table-column title="解析方式" :width="95">
            <template #cell="{ record }">{{ record.parseMode || '—' }}</template>
          </a-table-column>
          <a-table-column title="工具数" :width="80">
            <template #cell="{ record }"><span class="mono">{{ record.toolCount }}</span></template>
          </a-table-column>
          <a-table-column title="导入服务" :width="120">
            <template #cell="{ record }">
              <span class="mono small">{{ record.importedServiceId || '—' }}</span>
            </template>
          </a-table-column>
          <a-table-column title="摘要 / 失败原因" :min-width="220">
            <template #cell="{ record }">
              <span class="small">{{ record.error || record.summary || '—' }}</span>
            </template>
          </a-table-column>
          <a-table-column title="操作人" :width="90">
            <template #cell="{ record }">{{ record.ownerActor }}</template>
          </a-table-column>
          <a-table-column title="时间" :width="140">
            <template #cell="{ record }">{{ record.updatedAt }}</template>
          </a-table-column>
          <a-table-column title="操作" :width="80">
            <template #cell="{ record }">
              <a-link @click="viewJob(record)">详情</a-link>
            </template>
          </a-table-column>
        </template>
      </a-table>
      <div v-if="jobs.some((j) => j.status === '服务已删除')" class="small muted mt8">
        「服务已删除」表示该任务曾导入成功，但对应 MCP 服务已被删除。点「详情」可复用原解析结果重新导入。
      </div>
    </div>

    <!-- 任务详情抽屉：展示单个导入任务的解析结果与候选工具清单 -->
    <a-drawer v-model:visible="detailVisible" title="导入任务详情" :width="560" :footer="false">      <a-spin :loading="detailLoading" style="width: 100%">
        <template v-if="detail">
          <div class="row gap6 wrap mb12">
            <span class="chip">{{ repoTypeLabel(detail.repoType) }}</span>
            <span class="chip mono">{{ detail.owner }}/{{ detail.repo }}</span>
            <span v-if="detail.branch" class="chip">{{ detail.branch }}</span>
            <span class="chip">{{ detail.filesAnalyzed }} 个文件</span>
            <span class="chip" :class="detail.parseMode === '大模型' ? 'primary' : 'warning'">{{ detail.parseMode }}</span>
          </div>
          <a-link v-if="detail.repoUrl" :href="detail.repoUrl" target="_blank">查看仓库</a-link>
          <p class="summary mt8">{{ detail.summary }}</p>
          <div class="notice info">
            <icon-info-circle />
            内容为该任务留痕的解析结果；如已确认导入，可在「MCP 服务」中查看登记的工具。
          </div>
          <div class="small strong mt12 mb8">候选工具（{{ detail.tools.length }}）</div>
          <div v-for="(t, i) in detail.tools" :key="i" class="job-tool-card">
            <div class="row between gap8">
              <b class="mono">{{ t.name }}</b>
              <span class="row gap6">
                <span class="chip small">{{ t.method }}</span>
                <span class="chip small">{{ t.source }}</span>
              </span>
            </div>
            <div class="small muted mt8">{{ t.description || '—' }}</div>
          </div>
          <div v-if="!detail.tools.length" class="small muted">该任务未解析到工具定义。</div>
        </template>
      </a-spin>
    </a-drawer>

    <!-- 解析进度遮罩：LLM 解析实测 46~165 秒，必须给出阻塞式反馈，否则用户会以为页面卡死 -->
    <a-modal
      :visible="parsing"
      :footer="false"
      :closable="false"
      :mask-closable="false"
      :width="460"
      title="正在解析仓库"
    >
      <div class="progress-box">
        <a-spin size="32" />
        <div class="progress-step">{{ parseStep }}</div>
        <a-progress :percent="parsePercent" :show-text="false" size="small" class="progress-bar" />
        <div class="small muted center">
          已用时 {{ elapsed }} 秒。大模型解析通常需要 45~120 秒，请勿关闭页面
        </div>
      </div>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 开发者中心 / 工具导入
 * 页面职责：粘贴第三方仓库链接 → 后端抓取关键文件 → 大模型解析候选 MCP 工具
 *           → 用户勾选并编辑 → 确认后走真实链路注册到 MCP 网关。
 * 用户场景：开发者已有现成 MCP/工具类仓库，希望免手填快速把工具接入平台。
 * 数据来源：后端 /api/v1/mcp/import（parse / confirm / jobs），全部为真实接口。
 * 关键交互：解析（带降级提示）、候选工具勾选编辑、确认导入、导入历史追溯。
 * 约束：仅允许公网 http/https 仓库链接；导入端点禁止 mock 地址；凭证只保存 secretRef 引用。
 */
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconExclamationCircle,
  IconInfoCircle,
  IconLink,
  IconSearch,
} from '@arco-design/web-vue/es/icon'
import {
  confirmMcpImport,
  getMcpImportJob,
  listMcpImportJobs,
  parseMcpRepo,
  type McpImportCandidateTool,
  type McpImportJobView,
  type McpImportParseResult,
} from '@/api/mcpImport'

// 与 MCP 网关注册规范保持一致的枚举
const TRANSPORTS = ['Streamable HTTP', 'SSE', 'stdio']
const AUTHS = ['OAuth2', 'API Key', 'mTLS']
const SYSTEMS = ['企业微信', '会议系统', 'OA 系统', '文档系统', 'CRM 系统', '工单系统', '其他']

const router = useRouter()

/* ---------------- 确认导入表单（提前声明，供解析预填与导入提交共用） ---------------- */
// 确认导入表单：目标服务配置（使用 ref 包装，便于脚本内显式访问）
const cfgForm = ref({
  serviceName: '',
  endpoint: '',
  system: '其他',
  transport: 'Streamable HTTP',
  auth: 'API Key',
  secretRef: '',
  description: '',
})
// 导入中标记
const importing = ref(false)

/* ---------------- 解析 ---------------- */
// 仓库链接输入
const repoUrl = ref('')
// 解析中标记（后端需抓取外部仓库并调用大模型，实测 45~165 秒）
const parsing = ref(false)
// 最近一次解析结果（任务 + 候选工具）
const result = ref<McpImportParseResult | null>(null)

/* ---------------- 解析进度（LLM 解析耗时长，必须给阻塞反馈） ---------------- */
const parseStep = ref('正在抓取仓库文件…')
const parsePercent = ref(5)
const elapsed = ref(0)
let progressTimer: ReturnType<typeof setInterval> | null = null

/** 阶段文案与它对应的时间点（秒）：与后端「抓取 → 拼提示词 → 模型解析」的实际顺序一致 */
const PARSE_STAGES: { at: number; text: string; percent: number }[] = [
  { at: 0, text: '正在抓取仓库文件…', percent: 5 },
  { at: 4, text: '已取到关键文件，正在筛选工具相关源码…', percent: 18 },
  { at: 10, text: '正在调用大模型解析工具清单…', percent: 35 },
  { at: 35, text: '大模型正在阅读 README 与源码…', percent: 55 },
  { at: 60, text: '仍在解析中，仓库较大时会久一些…', percent: 72 },
  { at: 100, text: '即将完成，正在整理候选工具…', percent: 88 },
]

function startParseProgress() {
  elapsed.value = 0
  parseStep.value = PARSE_STAGES[0].text
  parsePercent.value = PARSE_STAGES[0].percent
  progressTimer = setInterval(() => {
    elapsed.value += 1
    // 取最后一个已到达的阶段，进度条只前进不后退
    const reached = PARSE_STAGES.filter((s) => elapsed.value >= s.at)
    const stage = reached[reached.length - 1]
    parseStep.value = stage.text
    if (stage.percent > parsePercent.value) parsePercent.value = stage.percent
  }, 1000)
}

function stopParseProgress() {
  if (progressTimer) {
    clearInterval(progressTimer)
    progressTimer = null
  }
}

onUnmounted(stopParseProgress)

/** 发起解析：成功填充结果与确认表单预填，失败给出明确原因 */
async function startParse() {
  const url = repoUrl.value.trim()
  if (!url) {
    Message.warning('请输入仓库链接')
    return
  }
  if (!url.startsWith('http://') && !url.startsWith('https://')) {
    Message.warning('仓库链接必须是 http:// 或 https:// 地址')
    return
  }
  parsing.value = true
  result.value = null
  startParseProgress()
  try {
    const res = await parseMcpRepo(url)
    result.value = res
    // 预填确认表单：服务名与端点来自解析建议，用户可改
    cfgForm.value.serviceName = res.suggestedServiceName || `${res.repo}-mcp`
    cfgForm.value.endpoint = res.suggestedEndpoint || ''
    cfgForm.value.description = `来自 ${res.repoUrl} 的工具导入`
    if (!res.tools.length) {
      Message.warning(res.summary || '未解析到工具定义')
    } else {
      Message.success(`解析完成（${res.parseMode}），识别到 ${res.tools.length} 个候选工具`)
    }
  } catch (e) {
    Message.error((e as Error).message || '仓库解析失败')
  } finally {
    stopParseProgress()
    parsing.value = false
  }
}

/** 清空解析状态，回到导入入口 */
function resetAll() {
  result.value = null
  repoUrl.value = ''
  cfgForm.value.serviceName = ''
  cfgForm.value.endpoint = ''
}

/** 仓库类型展示名 */
function repoTypeLabel(type: string): string {
  const map: Record<string, string> = { github: 'GitHub', gitee: 'Gitee', gitlab: 'GitLab', other: '其他仓库' }
  return map[type] || type
}

/** 任务状态配色：成功绿 / 失败红 / 服务已删除灰 / 进行中橙 */
function jobStatusClass(status: string): string {
  if (status === '已导入' || status === '解析成功') return 'success'
  if (status === '解析失败' || status === '导入失败') return 'danger'
  if (status === '服务已删除') return ''
  return 'warning'
}

/** 已勾选的候选工具数 */
const selectedCount = computed(
  () => result.value?.tools.filter((t) => t.selected).length ?? 0,
)

/** 确认导入：仅提交勾选的工具，名称/示例在后端再次校验并按需推断 Schema */
async function submitImport() {
  if (!result.value) return
  const tools = result.value.tools.filter((t) => t.selected)
  if (!tools.length) {
    Message.warning('请至少勾选一个要导入的工具')
    return
  }
  // 示例参数必须为合法 JSON 对象，否则后端 Schema 推断无法执行
  for (const t of tools) {
    try {
      const parsed = JSON.parse(t.sample || '{}')
      if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
        throw new Error('不是 JSON 对象')
      }
    } catch {
      Message.warning(`工具「${t.name}」的示例参数不是合法 JSON 对象，请修正后重试`)
      return
    }
  }
  importing.value = true
  try {
    const payload: {
      jobId: string
      serviceName: string
      system: string
      transport: string
      auth: string
      endpoint: string
      secretRef?: string
      description?: string
      tools: McpImportCandidateTool[]
    } = {
      jobId: result.value.jobId,
      serviceName: cfgForm.value.serviceName.trim(),
      system: cfgForm.value.system,
      transport: cfgForm.value.transport,
      auth: cfgForm.value.auth,
      endpoint: cfgForm.value.endpoint.trim(),
      tools,
    }
    if (cfgForm.value.secretRef.trim()) payload.secretRef = cfgForm.value.secretRef.trim()
    if (cfgForm.value.description.trim()) payload.description = cfgForm.value.description.trim()
    const res = await confirmMcpImport(payload)
    Message.success(`导入完成：服务「${res.serviceName}」已注册，共登记 ${res.toolCount} 个工具`)
    result.value = null
    repoUrl.value = ''
    loadJobs()
    // 带上 serviceId 过去，落地即打开该服务的详情，省掉「回列表再找一遍」
    router.push({ path: '/developer', query: { serviceId: res.serviceId } })
  } catch (e) {
    Message.error((e as Error).message || '导入失败')
  } finally {
    importing.value = false
  }
}

/* ---------------- 导入历史 ---------------- */
// 导入任务清单
const jobs = ref<McpImportJobView[]>([])
// 历史加载标记
const jobsLoading = ref(true)

/** 拉取导入历史 */
async function loadJobs() {
  try {
    jobs.value = await listMcpImportJobs()
  } catch (e) {
    Message.error((e as Error).message || '导入历史加载失败')
  } finally {
    jobsLoading.value = false
  }
}

onMounted(loadJobs)

/* ---------------- 任务详情 ---------------- */
const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<McpImportParseResult | null>(null)

/** 查看单个导入任务：拉取任务详情，展示留痕的解析结果与候选工具清单 */
async function viewJob(record: McpImportJobView) {
  detailVisible.value = true
  detailLoading.value = true
  detail.value = null
  try {
    detail.value = await getMcpImportJob(record.id)
  } catch (e) {
    Message.error((e as Error).message || '任务详情加载失败')
    detailVisible.value = false
  } finally {
    detailLoading.value = false
  }
}
</script>

<style scoped>
.stretch {
  align-items: stretch;
}
.stretch .arco-btn {
  height: auto;
  min-height: 32px;
}
/* 解析进度遮罩：让漫长的模型解析有明确反馈 */
.progress-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14px;
  padding: 16px 0 12px;
  text-align: center;
}
.progress-step {
  font-size: 14px;
  font-weight: 500;
}
.progress-bar {
  width: 100%;
}
.center {
  text-align: center;
}
.summary {
  margin: 0 0 12px;
  font-size: 12.5px;
  color: var(--ink-2);
  line-height: 1.7;
}
.tool-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(360px, 1fr));
  gap: 12px;
}
.tool-card {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 12px 14px;
}
.tool-card.off {
  opacity: 0.55;
}
.confirm-box {
  border: 1px solid var(--line-2);
  border-radius: 8px;
  padding: 12px 14px;
  background: var(--fill-1);
}
.job-tool-card {
  border: 1px solid var(--line-2);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
}
.grid2 {
  display: grid;
  grid-template-columns: 1fr 120px;
  gap: 0 12px;
}
.grid3 {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 0 12px;
}
.mono {
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
}
</style>
