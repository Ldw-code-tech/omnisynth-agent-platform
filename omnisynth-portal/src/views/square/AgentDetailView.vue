<template>
  <!--
    智能体详情
    页面职责：展示单个智能体的概览、输入输出、权限与版本历史，并提供订阅/试用/进工作台入口。
    用户场景：业务人员从广场进入，确认能力与风险后订阅或试用；开发者进入工作台继续编排。
    数据来源：api.getAgent、api.favorites（读），api.toggleFavorite（写）；试用回答来自后端会话与模型路由。
    权限与路由：路由 /square/:id，meta.module = 'square'；进工作流额外校验 user.canAccess('create')。
    一期边界：智能体历史版本链接口尚未提供，仅展示当前生效版本。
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
                  输出遵循平台统一响应包；hitl_required 标识该动作是否需要人工确认后执行。
                </div>
              </div>
            </a-tab-pane>

            <a-tab-pane key="permission" title="权限">
              <div class="tab-body">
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
                <!-- 版本记录：当前生效版本来自 AgentView -->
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
                {{ agent.status === '已上线' ? '可直接试用' : '未上线' }}
              </span>
            </div>
            <div class="panel-b">
              <div class="small muted mb8">试用会创建真实会话，回答、思考过程与引用来源均由模型路由真实返回。</div>
              <div class="trial-hint">
                支持多轮对话、思考过程展开、引用来源查看与回答反馈，试用记录自动保存到「我的工作」。
              </div>
              <a-button type="primary" long class="mt8" @click="openTrial">
                <template #icon><icon-send /></template>开始试用
              </a-button>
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

    <!-- 在线试用抽屉：与门户智能体对话同一套三块布局（左历史对话 / 中对话+输入 / 右详情） -->
    <a-drawer
      v-model:visible="trialVisible"
      :width="1180"
      :footer="false"
      unmount-on-close
      title="在线试用"
    >
      <div v-if="agent" class="trial-chat" :class="{ 'right-open': trialInfoOpen }">
        <AgentChatPanel :agent="agent" :show-head="false" :user-name="user.name" />
        <aside class="trial-info" :class="{ open: trialInfoOpen }">
          <div class="ti-head">
            <b>智能体详情</b>
            <button class="ti-close" title="收起" @click="trialInfoOpen = false">×</button>
          </div>
          <div class="ti-avatar">{{ agent.name.slice(0, 1) }}</div>
          <h3>{{ agent.name }}</h3>
          <div class="ti-tags">
            <span>{{ agent.form }}</span>
            <span class="soft">{{ agent.agentType }}</span>
          </div>
          <div class="ti-stats">
            <div><b>{{ agent.version }}</b><span>版本</span></div>
            <div><b>{{ agent.calls }}</b><span>使用量</span></div>
          </div>
          <h4>应用简介</h4>
          <p>{{ agent.description }}</p>
          <template v-if="agent.capabilities?.length">
            <h4>能力清单</h4>
            <ul>
              <li v-for="c in agent.capabilities" :key="c">{{ c }}</li>
            </ul>
          </template>
          <div class="ti-owner">归属：{{ agent.domain }} · {{ agent.owner }}</div>
        </aside>
        <button v-if="!trialInfoOpen" class="ti-open" title="展开智能体详情" @click="trialInfoOpen = true">
          详情
        </button>
      </div>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 智能体详情
 * 用户场景：业务人员从广场进入，确认智能体的能力、权限与风险后订阅或直接试用；
 * 开发者可从「进入工作台」继续编排，审批人重点关注 HITL 与版本记录。
 * 数据来源：api.getAgent / api.favorites / api.toggleFavorite；试用由 AgentChatPanel 走真实会话与流式接口。
 * 边界：历史版本链接口尚未提供，仅展示当前生效版本。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconArrowLeft, IconCheckCircle, IconExperiment, IconLock, IconMessage,
  IconPlayArrow, IconRobot, IconSafe, IconSend, IconSettings, IconStar, IconStarFill, IconUser
} from '@arco-design/web-vue/es/icon'
import type { Agent, AgentForm } from '@/types'
import { api } from '@/api'
import { useUserStore } from '@/stores/user'
import AgentChatPanel from '@/components/ai-chat/AgentChatPanel.vue'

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
/** 试用抽屉：打开后即进入完整 AI 对话（多轮、思考过程、引用来源、消息操作） */
const trialVisible = ref(false)
/** 试用抽屉内右侧「智能体详情」抽屉展开状态 */
const trialInfoOpen = ref(true)

/** 版本记录结构：当前版本由 AgentView 提供 */
interface VersionRecord {
  version: string
  time: string
  operator: string
  note: string
  current?: boolean
}

/** 版本历史：仅展示后端当前生效版本，历史版本链接口尚未提供 */
const versionHistory = computed<VersionRecord[]>(() => {
  const a = agent.value
  if (!a) return []
  return [{ version: a.version, time: a.updatedAt, operator: a.owner, note: '当前生效版本', current: true }]
})

/** 响应结构示意：只描述统一响应包与人工确认标记，不伪造运行数据 */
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
      hitl_required: a.hitl
    }
  }, null, 2)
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
    '流程执行型': 'background:var(--brand-bg);color:var(--brand)',
    '检索问答型': 'background:var(--success-bg);color:#00b42a',
    '内容生成型': 'background:var(--warning-bg);color:#ff7d00',
    '审核校验型': 'background:var(--danger-bg);color:#f53f3f',
    '监测预警型': 'background:var(--purple-bg);color:#722ed1',
    '交互服务型': 'background:var(--cyan-bg);color:#13c2c2'
  }
  return map[form] || 'background:var(--fill-2);color:var(--ink-2)'
}

/** 订阅/取消订阅：接口返回最新收藏列表，订阅态由 favorite 计算属性派生 */
async function toggleFav() {
  if (!agent.value) return
  favorites.value = await api.toggleFavorite(agent.value.id)
  Message.success(favorite.value ? '已订阅，更新动态将推送提醒' : '已取消订阅')
}

/** 头部「在线试用」：打开试用抽屉，直接进入多轮对话 */
function focusTrial() {
  openTrial()
}

/** 打开始用抽屉：未上线智能体仅提示，避免产生无效会话 */
function openTrial() {
  if (!agent.value) return
  if (agent.value.status !== '已上线') {
    Message.warning('该智能体尚未上线，暂不支持试用')
    return
  }
  trialVisible.value = true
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
.m-card { border: 1px solid var(--line); border-radius: 8px; padding: 10px 12px; background: var(--fill-1); }
.m-k { font-size: 11.5px; color: var(--ink-3); }
.m-v { font-size: 22px; font-weight: 700; letter-spacing: -0.4px; margin-top: 4px; }
.m-v small { font-size: 12px; font-weight: 400; color: var(--ink-3); margin-left: 2px; }
.m-date { font-size: 13px; padding-top: 7px; }

.cap-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
.cap-item {
  display: flex; align-items: center; gap: 8px;
  border: 1px solid var(--line); border-radius: 8px;
  padding: 9px 12px; font-size: 12.5px; color: var(--ink-2); background: var(--panel-bg);
}
.cap-ic { color: var(--success); flex: 0 0 auto; }

.code-block {
  margin: 0; padding: 12px 14px; border-radius: 8px;
  background: var(--fill-1); border: 1px solid var(--line-2);
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
  font-size: 11.5px; line-height: 1.7; color: var(--ink-2);
  white-space: pre-wrap; word-break: break-all;
}

.perm-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; margin-top: 12px; }
.perm-card { border: 1px solid var(--line); border-radius: 8px; padding: 14px; background: var(--fill-1); }
.perm-h { display: flex; align-items: center; gap: 6px; font-size: 13px; font-weight: 600; margin-bottom: 6px; }
.chips { display: flex; flex-wrap: wrap; gap: 6px; }

.detail-side { position: sticky; top: 16px; }
/* 试用抽屉：左（对话组件内置历史对话抽屉）+ 中（对话与输入）+ 右（详情抽屉） */
.trial-chat {
  position: relative;
  height: calc(100vh - 140px);
  display: flex;
  gap: 12px;
  min-height: 0;
}
/* 右侧详情抽屉：收起时塌缩为 0，展开时滑入 */
.trial-info {
  flex: 0 0 0;
  width: 0;
  opacity: 0;
  overflow: hidden;
  padding: 0;
  border: none;
  border-radius: 12px;
  background: #fff;
  pointer-events: none;
  transition: flex-basis .24s ease, width .24s ease, opacity .18s ease, padding .24s ease;
}
.trial-info.open {
  flex: 0 0 268px;
  width: 268px;
  opacity: 1;
  padding: 18px 16px;
  border: 1px solid var(--line-2);
  overflow-y: auto;
  pointer-events: auto;
}
.ti-head { display: flex; align-items: center; justify-content: space-between; padding-bottom: 10px; border-bottom: 1px solid var(--line-2); }
.ti-head b { font-size: 13px; }
.ti-close {
  width: 22px; height: 22px; line-height: 1; border: 1px solid var(--line-2); border-radius: 6px;
  background: #fff; color: var(--ink-3); cursor: pointer;
}
.ti-close:hover { border-color: var(--brand); color: var(--brand); }
.ti-avatar {
  width: 62px; height: 62px; margin: 16px auto 10px; border-radius: 18px; display: grid; place-items: center;
  color: #fff; font-size: 24px; font-weight: 700; background: linear-gradient(135deg, #4d6bfe, #7c5cff);
}
.trial-info h3 { margin: 0 0 8px; font-size: 15px; text-align: center; }
.ti-tags { display: flex; justify-content: center; gap: 6px; flex-wrap: wrap; }
.ti-tags span { font-size: 11px; color: #4d6bfe; background: #eef2ff; padding: 2px 9px; border-radius: 999px; }
.ti-tags span.soft { color: var(--ink-2); background: var(--fill-1); }
.ti-stats {
  display: grid; grid-template-columns: repeat(2, 1fr); gap: 4px; margin: 14px 0;
  padding: 10px 0; border-top: 1px solid var(--line-2); border-bottom: 1px solid var(--line-2);
}
.ti-stats div { display: flex; flex-direction: column; gap: 2px; text-align: center; }
.ti-stats b { font-size: 13px; }
.ti-stats span { font-size: 11px; color: var(--ink-3); }
.trial-info h4 { margin: 14px 0 6px; font-size: 12.5px; }
.trial-info p, .trial-info ul { margin: 0; font-size: 12px; color: var(--ink-3); line-height: 1.75; }
.trial-info ul { padding-left: 16px; }
.ti-owner { margin-top: 14px; padding-top: 10px; border-top: 1px solid var(--line-2); font-size: 11.5px; color: var(--ink-3); }
/* 详情收起后的悬浮展开按钮 */
.ti-open {
  position: absolute; right: 0; top: 50%; transform: translateY(-50%);
  padding: 12px 6px; border: 1px solid var(--line-2); border-right: none; border-radius: 8px 0 0 8px;
  background: #fff; color: var(--ink-2); font-size: 12px; line-height: 1.2; cursor: pointer; z-index: 5;
}
.ti-open:hover { border-color: var(--brand); color: var(--brand); }
.trial-hint { font-size: 12px; color: #86909c; line-height: 1.7; }
.trial-panel { overflow: hidden; }
.side-sub-h { border-top: 1px solid var(--line-2); }
.side-info { padding: 10px 16px 14px; }
.info-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; font-size: 12.5px; padding: 6px 0; }
.info-row > span { color: var(--ink-3); flex: 0 0 auto; }
.info-row > b { font-weight: 500; text-align: right; word-break: break-all; }
.trial-answer { margin-top: 12px; border: 1px solid var(--primary-3, #94bfff); background: var(--brand-bg); border-radius: 8px; padding: 10px 12px; }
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
