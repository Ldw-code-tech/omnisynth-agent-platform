<template>
  <!--
    智能体详情
    页面职责：展示单个智能体的概览、输入输出、权限与版本历史，并提供订阅/试用/进工作台入口。
    用户场景：业务人员从广场进入，确认能力与风险后订阅或试用；开发者进入工作台继续编排。
    数据来源：src/api 的 api.getAgent、api.favorites（读），api.toggleFavorite（写）；试用回答为前端模拟。
    权限与路由：路由 /square/:id，meta.module = 'square'；进工作流额外校验 user.canAccess('create')。
    一期边界：版本历史与试用回答为静态/模拟数据，未接真实运行引擎与版本接口。
  -->
  <div class="agent-detail">
    <!-- 用户场景：从广场点入详情，先看「能不能用、怎么用、谁负责」，再决定订阅 / 试用 / 进工作台 -->
    <!-- 加载态：详情请求中显示居中 spin -->
    <div v-if="loading" class="panel panel-b loading-box">
      <a-spin :size="28" tip="加载智能体详情..." />
    </div>

    <!-- 加载失败兜底：路由 id 不存在或已下线时，给出明确返回路径 -->
    <a-result
      v-else-if="!agent"
      status="404"
      title="未找到该智能体"
      subtitle="该智能体可能已下线、被删除，或当前地址有误。"
    >
      <template #extra>
        <a-button type="primary" @click="router.push('/square')">返回智能体广场</a-button>
      </template>
    </a-result>

    <template v-else-if="agent">
      <!-- 头部：身份信息 + 一键动作 -->
      <div class="page-head">
        <div class="head-left">
          <a-button type="text" size="small" class="back-btn" @click="router.push('/square')">
            <template #icon><icon-arrow-left /></template>返回广场
          </a-button>
          <div class="row gap12 mt8 head-main">
            <div class="agent-logo" :style="iconStyle(agent.form)">
              <icon-robot :size="26" />
            </div>
            <div class="flex1">
              <div class="row gap8 wrap">
                <h1>{{ agent.name }}</h1>
                <span class="chip" :class="statusClass(agent.status)"><span class="dot"></span>{{ agent.status }}</span>
                <span v-if="agent.hitl" class="chip danger">HITL 人工确认</span>
              </div>
              <div class="desc">
                版本 <b class="mono">{{ agent.version }}</b> · {{ agent.form }} · 责任人 {{ agent.owner }} ·
                优先级 <b>{{ agent.priority }}</b> · 更新于 {{ agent.updatedAt }}
              </div>
            </div>
          </div>
        </div>
        <!-- 一键动作：订阅 / 进入工作台 / 在线试用 -->
        <div class="acts">
          <a-button @click="toggleFav">
            <template #icon>
              <icon-star-fill v-if="favorite" style="color: #ffb400" />
              <icon-star v-else />
            </template>
            {{ favorite ? '已订阅' : '订阅' }}
          </a-button>
          <a-button @click="router.push(`/create/workbench/${agent.id}`)">
            <template #icon><icon-experiment /></template>进入工作台
          </a-button>
          <a-button type="primary" @click="focusTrial">
            <template #icon><icon-play-arrow /></template>在线试用
          </a-button>
        </div>
      </div>

      <!-- HITL 风险提示：命中高风险动作时强制人工确认，运营/审核同学最先关注这一点 -->
      <div v-if="agent.hitl" class="notice danger">
        <icon-safe />
        该智能体包含高风险动作（如对外发送、用印、派单），执行前将强制插入「人工确认」节点，确认记录全程留痕。
      </div>

      <!-- 详情主体：左侧标签页展示概览/输入输出/权限/版本，右侧固定试用与归属卡片 -->
      <div class="detail-grid">
        <!-- 左侧主体：概览 / 输入输出 / 权限 / 版本历史 -->
        <div class="panel detail-main">
          <a-tabs v-model:active-key="tab" class="detail-tabs">
            <a-tab-pane key="overview" title="概览">
              <div class="tab-body">
                <div class="sec-title">简介</div>
                <p class="desc-text">{{ agent.description }}</p>

                <div class="sec-title mt16">关键指标</div>
                <div class="metrics">
                  <div class="m-card">
                    <div class="m-k">累计调用量</div>
                    <div class="m-v mono">{{ agent.calls.toLocaleString() }}</div>
                  </div>
                  <div class="m-card">
                    <div class="m-k">成功率</div>
                    <div class="m-v mono">{{ agent.successRate }}<small>%</small></div>
                  </div>
                  <div class="m-card">
                    <div class="m-k">满意度</div>
                    <div class="m-v mono">{{ agent.satisfaction }}<small>%</small></div>
                  </div>
                  <div class="m-card">
                    <div class="m-k">更新时间</div>
                    <div class="m-v m-date mono">{{ agent.updatedAt }}</div>
                  </div>
                </div>

                <div class="sec-title mt16">能力清单</div>
                <div v-if="agent.capabilities.length" class="cap-grid">
                  <div v-for="c in agent.capabilities" :key="c" class="cap-item">
                    <icon-check-circle class="cap-ic" />
                    <span>{{ c }}</span>
                  </div>
                </div>
                <div v-else class="empty-box">暂未配置能力清单</div>
              </div>
            </a-tab-pane>

            <a-tab-pane key="io" title="输入输出">
              <div class="tab-body">
                <div class="sec-title">输入参数</div>
                <a-table :data="agent.inputs" :pagination="false" row-key="name" size="small">
                  <template #columns>
                    <a-table-column title="参数名" data-index="name">
                      <template #cell="{ record }"><span class="mono">{{ record.name }}</span></template>
                    </a-table-column>
                    <a-table-column title="类型" data-index="type" :width="100" />
                    <a-table-column title="必填" :width="90">
                      <template #cell="{ record }">
                        <span class="chip" :class="record.required ? 'danger' : ''">
                          {{ record.required ? '必填' : '可选' }}
                        </span>
                      </template>
                    </a-table-column>
                    <a-table-column title="说明" data-index="desc" />
                  </template>
                </a-table>

                <div class="sec-title mt16">输出示例</div>
                <pre class="code-block">{{ outputExample }}</pre>
                <div class="small muted mt8">
                  开发逻辑：输出遵循平台统一响应包，citations 字段用于前端展示引用溯源，trace_id 用于审计与排障。
                </div>
              </div>
            </a-tab-pane>

            <a-tab-pane key="permission" title="权限">
              <div class="tab-body">
                <div class="notice info">
                  <icon-lock />
                  一期权限采用「使用轨 / 管理轨」双轨：使用轨决定谁能调用与检索，管理轨决定谁能编排、发布与授权，二者相互独立。
                </div>
                <div class="perm-grid">
                  <div class="perm-card">
                    <div class="perm-h"><icon-user />使用权限（使用轨）</div>
                    <p class="small muted">控制智能体调用、知识库检索与结果查看范围。</p>
                    <div class="chips mt8">
                      <span v-for="s in agent.usageScopes" :key="s" class="chip primary">{{ s }}</span>
                    </div>
                    <div class="small muted mt12">可见范围：{{ agent.visibleTo.join('、') || '未配置' }}</div>
                  </div>
                  <div class="perm-card">
                    <div class="perm-h"><icon-settings />管理权限（管理轨）</div>
                    <p class="small muted">控制节点编排、版本发布、权限授予与下线操作。</p>
                    <div class="chips mt8">
                      <span v-for="s in agent.manageScopes" :key="s" class="chip warning">{{ s }}</span>
                    </div>
                    <div class="small muted mt12">
                      当前身份 {{ user.roleName }} · {{ user.canManage('智能体') ? '具备管理轨操作权限' : '仅可使用，无管理权限' }}
                    </div>
                  </div>
                </div>
              </div>
            </a-tab-pane>

            <a-tab-pane key="versions" title="版本历史">
              <div class="tab-body">
                <!-- 静态版本记录：接入真实后端后替换为 api.listVersions(agentId) -->
                <a-timeline>
                  <a-timeline-item
                    v-for="v in versionHistory"
                    :key="v.version"
                    :dot-color="v.current ? '#165dff' : '#c9cdd4'"
                  >
                    <div class="row gap8 wrap">
                      <b class="mono">{{ v.version }}</b>
                      <span v-if="v.current" class="chip primary">当前版本</span>
                      <span class="small muted">{{ v.time }} · 操作人 {{ v.operator }}</span>
                    </div>
                    <div class="small muted mt8">{{ v.note }}</div>
                  </a-timeline-item>
                </a-timeline>
              </div>
            </a-tab-pane>
          </a-tabs>
        </div>

        <!-- 右侧固定卡片：在线试用 + 归属信息 -->
        <div ref="trialPanel" class="detail-side">
          <div class="panel trial-panel">
            <div class="panel-h">
              <b>在线试用</b>
              <span class="chip" :class="agent.status === '已上线' ? 'success' : 'warning'">
                {{ agent.status === '已上线' ? '可直接试用' : '演示环境' }}
              </span>
            </div>
            <div class="panel-b">
              <div class="small muted mb8">演示环境：回答由前端模拟生成，Token / 耗时为占位数据。</div>
              <a-textarea
                v-model="trialInput"
                :rows="4"
                :max-length="200"
                show-word-limit
                placeholder="输入一个业务问题，例如：出差住宿超标需要什么审批？"
              />
              <a-button type="primary" long class="mt8" :loading="trialLoading" @click="runTrial">
                <template #icon><icon-send /></template>开始试用
              </a-button>

              <div v-if="trialAnswer" class="trial-answer">
                <div class="ta-head"><icon-message /> 模拟回答</div>
                <div class="ta-body">{{ trialAnswer }}</div>
                <div class="chips mt8">
                  <span v-for="(c, i) in trialCitations" :key="c" class="chip primary">
                    [{{ i + 1 }}] {{ c }}
                  </span>
                </div>
              </div>

              <div class="trial-meta">
                <span>Token <b class="mono">{{ trialTokens }}</b></span>
                <span>耗时 <b class="mono">{{ trialElapsed }} ms</b></span>
                <span class="muted">演示值</span>
              </div>
            </div>

            <div class="panel-h side-sub-h"><b>归属信息</b></div>
            <div class="panel-b side-info">
              <div class="info-row"><span>业务域</span><b>{{ agent.domain }}</b></div>
              <div class="info-row"><span>场景组</span><b>{{ agent.group }}</b></div>
              <div class="info-row">
                <span>关联工作流</span>
                <a-link v-if="agent.workflowId" @click="goWorkflow">{{ agent.workflowId }}</a-link>
                <b v-else class="muted">未关联</b>
              </div>
              <div class="info-row"><span>责任人</span><b>{{ agent.owner }}</b></div>
              <div class="info-row"><span>优先级</span><b>{{ agent.priority }}</b></div>
            </div>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 智能体详情
 * 用户场景：业务人员从广场进入，确认智能体的能力、权限与风险后订阅或直接试用；
 * 开发者可从「进入工作台」继续编排，审批人重点关注 HITL 与版本记录。
 * 数据来源：api.getAgent / api.favorites / api.toggleFavorite（一期 Mock，二期替换 HTTP）。
 * 边界：试用回答与版本记录为前端模拟数据，不落库、不计入真实调用指标。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconArrowLeft, IconCheckCircle, IconExperiment, IconLock, IconMessage,
  IconPlayArrow, IconRobot, IconSafe, IconSend, IconSettings, IconStar, IconStarFill, IconUser
} from '@arco-design/web-vue/es/icon'
import type { Agent, AgentForm } from '@/types'
import { api } from '@/api'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const user = useUserStore()

/** 详情加载态：默认 true，避免首屏闪现 404 兜底 */
const loading = ref(true)
/** 当前智能体；为 null 时展示 404 兜底 */
const agent = ref<Agent | null>(null)
/** 当前用户订阅列表：用于计算订阅按钮态 */
const favorites = ref<string[]>([])
/** 左侧标签页当前 key：概览/输入输出/权限/版本 */
const tab = ref('overview')

/** 订阅态由本地收藏库驱动，与广场页共用同一份数据 */
const favorite = computed(() => !!agent.value && favorites.value.includes(agent.value.id))

/** 右侧试用卡片根节点：用于「在线试用」按钮滚动定位与聚焦 */
const trialPanel = ref<HTMLElement | null>(null)
/** 试用输入内容 */
const trialInput = ref('')
/** 模拟调用进行中：控制按钮 loading */
const trialLoading = ref(false)
/** 模拟回答文本 */
const trialAnswer = ref('')
/** 模拟 Token 消耗，仅供演示 */
const trialTokens = ref(0)
/** 模拟耗时（毫秒） */
const trialElapsed = ref(0)
/** 模拟调用定时器：组件卸载时清理，避免回调在销毁后仍执行 */
let trialTimer: number | undefined

/** 版本记录结构：一期为静态演示数据；真实环境由后端版本链接口下发 */
interface VersionRecord {
  version: string
  time: string
  operator: string
  note: string
  current?: boolean
}

/** 版本历史：从当前版本向前回溯小版本，拼出最多 3 条记录 */
const versionHistory = computed<VersionRecord[]>(() => {
  const a = agent.value
  if (!a) return []
  const parts = a.version.replace('v', '').split('.').map(Number)
  let major = parts[0] ?? 1
  let minor = parts[1] ?? 0
  const versions: string[] = [a.version]
  // 逐个小版本回溯，minor 归零后向 major 借位，避免出现重复/负数版本号
  while (versions.length < 3) {
    if (minor > 0) minor -= 1
    else if (major > 0) {
      major -= 1
      minor = 9
    } else break
    versions.push(`v${major}.${minor}`)
  }
  const times = [a.updatedAt, '2026-11-18', '2026-10-12']
  const notes = [
    '当前生效版本：优化业务规则校验与结果结构',
    '补充 HITL 人工确认与异常兜底策略',
    '首次上线，完成场景验收与灰度观察'
  ]
  return versions.map((version, i) => ({
    version,
    time: times[i] ?? '2026-10-12',
    operator: a.owner,
    note: notes[i] ?? '历史版本',
    current: i === 0
  }))
})

/** 输出示例：按平台统一响应包拼装，citations 供引用溯源、trace_id 供审计排障 */
const outputExample = computed(() => {
  const a = agent.value
  if (!a) return ''
  return JSON.stringify({
    code: 0,
    message: 'success',
    data: {
      agent_id: a.id,
      agent_name: a.name,
      result: '结构化执行结果（按智能体形态返回）',
      citations: [`《${a.domain} · 制度与流程库》`, '业务系统 MCP 返回结果'],
      hitl_required: a.hitl,
      trace_id: 'trace-20261204-demo'
    }
  }, null, 2)
})

/** 模拟引用：按业务域与智能体名称生成两条引用来源 */
const trialCitations = computed(() => {
  const a = agent.value
  if (!a) return []
  return [`《${a.domain} · 制度与流程库》`, `${a.name} · 运行与审计记录`]
})

/** 状态到标签样式映射：已上线/灰度中/待审核/已下线 */
function statusClass(s: Agent['status']) {
  const map: Record<string, string> = {
    '已上线': 'success', '灰度中': 'warning', '待审核': 'primary', '已下线': 'danger'
  }
  return map[s] || ''
}

/** 按形态返回图标底色，与广场卡片保持一致 */
function iconStyle(form: AgentForm) {
  const map: Record<string, string> = {
    '流程执行型': 'background:#e8f3ff;color:#165dff',
    '检索问答型': 'background:#e8ffea;color:#00b42a',
    '内容生成型': 'background:#fff7e8;color:#ff7d00',
    '审核校验型': 'background:#ffece8;color:#f53f3f',
    '监测预警型': 'background:#f5e8ff;color:#722ed1',
    '交互服务型': 'background:#e8fffb;color:#13c2c2'
  }
  return map[form] || 'background:#f2f3f5;color:#4e5969'
}

/** 订阅/取消订阅：接口返回最新收藏列表，订阅态由 favorite 计算属性派生 */
async function toggleFav() {
  if (!agent.value) return
  favorites.value = await api.toggleFavorite(agent.value.id)
  Message.success(favorite.value ? '已订阅，更新动态将推送提醒' : '已取消订阅')
}

/** 头部「在线试用」：滚动到右侧卡片并聚焦输入框 */
function focusTrial() {
  trialPanel.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  const el = trialPanel.value?.querySelector('textarea')
  if (el instanceof HTMLTextAreaElement) el.focus()
}

/** 模拟一次调用：800ms 后返回占位回答与 Token/耗时；真实环境应调用运行引擎并流式返回 */
function runTrial() {
  if (!agent.value || trialLoading.value) return
  const q = trialInput.value.trim()
  if (!q) {
    Message.warning('请先输入试用问题')
    return
  }
  trialLoading.value = true
  trialAnswer.value = ''
  trialTokens.value = 0
  trialElapsed.value = 0
  const current = agent.value
  const started = Date.now()
  // 用定时器模拟网络与推理延迟，卸载时会被清理
  trialTimer = window.setTimeout(() => {
    trialAnswer.value =
      `（演示回答）针对「${q}」，${current.name} 将先按「${current.capabilities[0] || '业务规则'}」处理，` +
      `再结合${current.domain}的权限范围检索依据，输出结构化结果并附引用。` +
      (current.hitl ? '\n\n注意：该动作命中高风险，结果需人工确认后才会正式执行。' : '')
    trialTokens.value = Math.round(q.length * 1.7) + 386
    trialElapsed.value = Date.now() - started
    trialLoading.value = false
    Message.success('试用回答已生成（演示数据）')
  }, 800)
}

/** 工作流详情属于创建中心，无权限角色仅提示，避免被路由守卫弹回首页 */
function goWorkflow() {
  const wfId = agent.value?.workflowId
  if (!wfId) return
  if (!user.canAccess('create')) {
    Message.warning('当前角色无工作流编排权限')
    return
  }
  router.push(`/create/workflows/${wfId}`)
}

/** 加载详情：路由参数 id 为空或不存在时置 null，模板会展示 404 兜底 */
async function load() {
  loading.value = true
  const id = String(route.params.id)
  agent.value = (await api.getAgent(id)) || null
  favorites.value = await api.favorites()
  loading.value = false
}

/** 进入页面即加载详情 */
onMounted(load)
/** 卸载时清理模拟调用定时器，防止组件销毁后回调仍执行 */
onBeforeUnmount(() => {
  if (trialTimer) window.clearTimeout(trialTimer)
})
</script>

<style scoped>
.loading-box { display: flex; align-items: center; justify-content: center; padding: 80px 0; }
.head-left { flex: 1; min-width: 0; }
.back-btn { margin-left: -8px; color: var(--ink-3); }
.head-main { align-items: flex-start; }
.agent-logo {
  width: 52px; height: 52px; border-radius: 12px; flex: 0 0 52px;
  display: flex; align-items: center; justify-content: center;
}
.detail-grid { display: grid; grid-template-columns: minmax(0, 1fr) 340px; gap: 16px; align-items: start; }
.detail-main { overflow: hidden; }
.detail-tabs :deep(.arco-tabs-nav) { padding: 0 16px; }
.detail-tabs :deep(.arco-tabs-content) { padding: 0 16px 16px; }
.tab-body { padding-top: 4px; }
.sec-title { font-size: 13px; font-weight: 600; color: var(--ink-1); margin-bottom: 8px; }
.desc-text { font-size: 12.5px; line-height: 1.75; color: var(--ink-2); }

.metrics { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; }
.m-card { border: 1px solid var(--line); border-radius: 8px; padding: 10px 12px; background: #fafbfc; }
.m-k { font-size: 11.5px; color: var(--ink-3); }
.m-v { font-size: 22px; font-weight: 700; letter-spacing: -0.4px; margin-top: 4px; }
.m-v small { font-size: 12px; font-weight: 400; color: var(--ink-3); margin-left: 2px; }
.m-date { font-size: 13px; padding-top: 7px; }

.cap-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
.cap-item {
  display: flex; align-items: center; gap: 8px;
  border: 1px solid var(--line); border-radius: 8px;
  padding: 9px 12px; font-size: 12.5px; color: var(--ink-2); background: #fff;
}
.cap-ic { color: var(--success); flex: 0 0 auto; }

.code-block {
  margin: 0; padding: 12px 14px; border-radius: 8px;
  background: #f7f8fa; border: 1px solid var(--line-2);
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
  font-size: 11.5px; line-height: 1.7; color: var(--ink-2);
  white-space: pre-wrap; word-break: break-all;
}

.perm-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; margin-top: 12px; }
.perm-card { border: 1px solid var(--line); border-radius: 8px; padding: 14px; background: #fafbfc; }
.perm-h { display: flex; align-items: center; gap: 6px; font-size: 13px; font-weight: 600; margin-bottom: 6px; }
.chips { display: flex; flex-wrap: wrap; gap: 6px; }

.detail-side { position: sticky; top: 16px; }
.trial-panel { overflow: hidden; }
.side-sub-h { border-top: 1px solid var(--line-2); }
.side-info { padding: 10px 16px 14px; }
.info-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; font-size: 12.5px; padding: 6px 0; }
.info-row > span { color: var(--ink-3); flex: 0 0 auto; }
.info-row > b { font-weight: 500; text-align: right; word-break: break-all; }
.trial-answer { margin-top: 12px; border: 1px solid #b9d3ff; background: var(--brand-bg); border-radius: 8px; padding: 10px 12px; }
.ta-head { display: flex; align-items: center; gap: 6px; font-size: 12px; font-weight: 600; color: var(--brand); }
.ta-body { margin-top: 6px; font-size: 12.5px; line-height: 1.7; color: var(--ink-1); white-space: pre-wrap; }
.trial-meta {
  display: flex; align-items: center; gap: 14px;
  margin-top: 12px; padding-top: 10px; border-top: 1px solid var(--line-2);
  font-size: 11.5px; color: var(--ink-3);
}
.trial-meta b { color: var(--ink-1); }

@media (max-width: 1200px) {
  .detail-grid { grid-template-columns: 1fr; }
  .detail-side { position: static; }
  .metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .perm-grid { grid-template-columns: 1fr; }
}
</style>
