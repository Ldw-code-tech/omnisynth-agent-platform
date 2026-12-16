<template>
  <div class="my-work">
    <!-- 用户场景：业务人员每天进入这里处理个人会话、任务、审批与人工确认，避免在多个系统间切换 -->
    <div class="page-head">
      <div>
        <h1>我的工作</h1>
      </div>
      <div class="acts">
        <a-button :loading="loading" @click="refresh">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
      </div>
    </div>

    <!-- 顶部指标：全部由下方四类 api 数据实时计算，避免手写常量 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">进行中会话<div class="stat-icon"><icon-message /></div></div>
        <div class="v">{{ activeSessions }}<small>个</small></div>
        <div class="d" style="color: var(--ink-3)">点击「我的会话」可继续对话</div>
      </div>
      <div class="stat-card">
        <div class="k">运行中任务<div class="stat-icon"><icon-thunderbolt /></div></div>
        <div class="v">{{ runningTasks }}<small>个</small></div>
        <div class="d" style="color: var(--ink-3)">来自工作流运行引擎</div>
      </div>
      <div class="stat-card">
        <div class="k">待我审批<div class="stat-icon"><icon-check-square /></div></div>
        <div class="v">{{ pendingApprovalCount }}<small>项</small></div>
        <div class="d" :style="{ color: pendingApprovalCount ? 'var(--warning)' : 'var(--ink-3)' }">
          {{ pendingApprovalCount ? '请及时处理，避免阻塞发布' : '暂无待审批事项' }}
        </div>
      </div>
      <div class="stat-card">
        <div class="k">待我确认<div class="stat-icon"><icon-clock-circle /></div></div>
        <div class="v">{{ pendingHitlCount }}<small>项</small></div>
        <div class="d" :style="{ color: pendingHitlCount ? 'var(--danger)' : 'var(--ink-3)' }">
          {{ pendingHitlCount ? '高风险动作需人工确认' : '暂无待确认事项' }}
        </div>
      </div>
    </div>

    <div class="panel work-panel">
      <a-tabs v-model:active-key="activeTab" class="work-tabs">
        <!-- 我的会话：点击行或「打开」进入右侧聊天抽屉 -->
        <a-tab-pane key="sessions">
          <template #title>
            我的会话 <span class="chip primary tab-count">{{ sessions.length }}</span>
          </template>
          <div class="tab-body">
            <div v-if="!sessions.length" class="empty-box">暂无会话，去智能体广场试用后会在这里生成。</div>
            <a-table
              v-else
              :data="sessions"
              :pagination="false"
              row-key="id"
              :loading="loading"
              @row-click="(r: any) => openSession(r as ChatSession)"
            >
              <template #columns>
                <a-table-column title="会话" data-index="title">
                  <template #cell="{ record }">
                    <b>{{ record.title }}</b>
                    <div class="tbl-sub">{{ record.agentName }}</div>
                  </template>
                </a-table-column>
                <a-table-column title="状态" :width="110">
                  <template #cell="{ record }">
                    <span class="chip" :class="sessionClass(record.status)">{{ record.status }}</span>
                  </template>
                </a-table-column>
                <a-table-column title="消息数" :width="90">
                  <template #cell="{ record }"><span class="mono">{{ record.messages.length }}</span></template>
                </a-table-column>
                <a-table-column title="更新时间" data-index="updatedAt" :width="170" />
                <a-table-column title="操作" :width="180">
                  <template #cell="{ record }">
                    <a-button size="mini" type="text" @click.stop="openSession(record)">打开</a-button>
                    <a-button
                      v-if="record.status === '进行中'"
                      size="mini" type="text" @click.stop="closeSession(record)"
                    >结束</a-button>
                    <a-button size="mini" type="text" status="danger" @click.stop="removeSession(record)">删除</a-button>
                  </template>
                </a-table-column>
              </template>
            </a-table>
          </div>
        </a-tab-pane>

        <!-- 我的任务：工作流执行记录，状态色用于快速识别异常 -->
        <a-tab-pane key="tasks">
          <template #title>
            我的任务 <span class="chip tab-count">{{ tasks.length }}</span>
          </template>
          <div class="tab-body">
            <div v-if="!tasks.length" class="empty-box">暂无任务记录。</div>
            <a-table v-else :data="tasks" :pagination="false" row-key="id" :loading="loading" :scroll="{ x: 860 }">
              <template #columns>
                <a-table-column title="工作流" data-index="workflowName">
                  <template #cell="{ record }">
                    <b>{{ record.workflowName }}</b>
                    <div class="tbl-sub mono">{{ record.workflowId }}</div>
                  </template>
                </a-table-column>
                <a-table-column title="状态" :width="100">
                  <template #cell="{ record }">
                    <span class="chip" :class="taskClass(record.status)"><span class="dot"></span>{{ record.status }}</span>
                  </template>
                </a-table-column>
                <a-table-column title="当前节点" data-index="currentNode" :width="120" />
                <a-table-column title="发起人" data-index="initiator" :width="110" />
                <a-table-column title="开始时间" data-index="startedAt" :width="170" />
                <a-table-column title="耗时" data-index="duration" :width="100">
                  <template #cell="{ record }"><span class="mono">{{ record.duration }}</span></template>
                </a-table-column>
              </template>
            </a-table>
          </div>
        </a-tab-pane>

        <!-- 我的审批：统一审批中心，通过后进入灰度，驳回退回草稿 -->
        <a-tab-pane key="approvals">
          <template #title>
            我的审批 <span class="chip warning tab-count">{{ pendingApprovalCount }}</span>
          </template>
          <div class="tab-body">
            <div class="row between approval-toolbar">
              <a-radio-group v-model="approvalScope" type="button" size="small" @change="onApprovalScopeChange">
                <a-radio value="pending">待我审批</a-radio>
                <a-radio value="processed">我已处理</a-radio>
                <a-radio value="mine">我发起的</a-radio>
              </a-radio-group>
              <a-input
                v-model="approvalKeyword"
                placeholder="搜索审批事项 / 申请人"
                allow-clear
                style="width: 240px"
                @press-enter="searchApprovals"
                @clear="searchApprovals"
              >
                <template #prefix><icon-search /></template>
              </a-input>
              <span class="small muted">通过后进入灰度；驳回退回草稿；结果写入审计</span>
            </div>

            <div v-if="!approvals.length" class="empty-box">{{ approvalEmptyText }}</div>
            <a-table v-else :data="approvals" :pagination="false" row-key="id" :loading="loading" :scroll="{ x: 980 }">
              <template #columns>
                <a-table-column title="审批事项" :width="240">
                  <template #cell="{ record }">
                    <b>{{ record.targetName }}</b>
                    <div class="tbl-sub">{{ approvalTypeText(record.targetType) }} · {{ record.targetVersion || '—' }}</div>
                  </template>
                </a-table-column>
                <a-table-column title="申请人" data-index="applicant" :width="100" />
                <a-table-column title="提交时间" data-index="createdAt" :width="160" />
                <a-table-column title="状态" :width="90">
                  <template #cell="{ record }">
                    <span class="chip" :class="approvalClass(record.status)">{{ record.status }}</span>
                  </template>
                </a-table-column>
                <a-table-column title="审批人 / 意见" :width="230">
                  <template #cell="{ record }">
                    <span v-if="record.reviewer">{{ record.reviewer }}</span>
                    <span v-else class="muted">—</span>
                    <div v-if="record.opinion" class="tbl-sub">{{ record.opinion }}</div>
                  </template>
                </a-table-column>
                <a-table-column title="操作" :width="250">
                  <template #cell="{ record }">
                    <template v-if="record.status === '待审批'">
                      <!-- 待我审批（含管理员合并进来的本人申请）展示通过/驳回 -->
                      <template v-if="approvalScope === 'pending'">
                        <a-button size="mini" type="primary" status="success" @click.stop="openDecision(record, true)">
                          <template #icon><icon-check /></template>通过
                        </a-button>
                        <a-button size="mini" type="primary" status="danger" style="margin-left: 6px" @click.stop="openDecision(record, false)">
                          <template #icon><icon-close /></template>驳回
                        </a-button>
                      </template>
                      <!-- 我发起的：管理员可自助审批，其他角色仅可撤回 -->
                      <template v-else-if="approvalScope === 'mine' && isAdmin">
                        <a-button size="mini" type="primary" status="success" @click.stop="openDecision(record, true)">
                          <template #icon><icon-check /></template>通过
                        </a-button>
                        <a-button size="mini" type="primary" status="danger" style="margin-left: 6px" @click.stop="openDecision(record, false)">
                          <template #icon><icon-close /></template>驳回
                        </a-button>
                      </template>
                      <a-button
                        v-if="approvalScope !== 'pending'"
                        size="mini"
                        style="margin-left: 6px"
                        @click.stop="withdrawApproval(record)"
                      >撤回</a-button>
                    </template>
                    <span v-else class="small muted">已处理</span>
                  </template>
                </a-table-column>
              </template>
            </a-table>
            <a-pagination
              v-if="approvalTotal > approvalPageSize"
              :total="approvalTotal"
              :current="approvalPage"
              :page-size="approvalPageSize"
              style="margin-top: 12px; justify-content: flex-end"
              @change="onApprovalPageChange"
            />
          </div>
        </a-tab-pane>

        <!-- 我的待确认：仅展示 status=待确认 的 HITL，点击卡片打开确认抽屉 -->
        <a-tab-pane key="hitl">
          <template #title>
            我的待确认 <span class="chip danger tab-count">{{ pendingHitlCount }}</span>
          </template>
          <div class="tab-body">
            <div v-if="!pendingHitl.length" class="empty-box">暂无待确认事项，保持高效。</div>
            <div v-else class="hitl-grid">
              <div v-for="h in pendingHitl" :key="h.id" class="hitl-card" @click="openHitl(h)">
                <div class="row between">
                  <span class="chip" :class="riskClass(h.risk)"><span class="dot"></span>{{ h.risk }}风险</span>
                  <span class="small muted">截止 {{ h.deadline }}</span>
                </div>
                <b class="hitl-title">{{ h.title }}</b>
                <div class="small muted">{{ h.agentName }} · {{ h.workflowName }}</div>
                <p class="hitl-payload">{{ h.payload }}</p>
                <div class="row between hitl-foot">
                  <span class="small muted">申请人 {{ h.applicant }} · {{ h.createdAt }}</span>
                  <a-button size="mini" type="primary" @click.stop="openHitl(h)">去确认</a-button>
                </div>
              </div>
            </div>
          </div>
        </a-tab-pane>

        <!-- 我的反馈：会话内评价沉淀为独立列表，并提供满意度统计 -->
        <a-tab-pane key="feedback">
          <template #title>
            我的反馈 <span class="chip tab-count">{{ feedbacks.length }}</span>
          </template>
          <div class="tab-body">
            <div class="feedback-stats">
              <div class="fb-stat"><span>评价总数</span><b>{{ feedbackStats.total }}</b></div>
              <div class="fb-stat"><span>平均评分</span><b>{{ feedbackStats.averageRating }}</b></div>
              <div class="fb-stat"><span>好评率</span><b>{{ feedbackStats.positiveRate }}%</b></div>
              <span class="small muted" style="margin-left: auto">
                评价统一在会话内提交，可在「我的会话」抽屉底部评分
              </span>
            </div>
            <div v-if="!feedbacks.length" class="empty-box">
              暂无评价，打开「我的会话」在抽屉底部提交评分。
            </div>
            <a-table v-else :data="feedbacks" :pagination="{ pageSize: 8 }" row-key="id">
              <template #columns>
                <a-table-column title="智能体 / 会话" :width="220">
                  <template #cell="{ record }">
                    <b>{{ record.agentName || '通用助手' }}</b>
                    <div class="tbl-sub mono">{{ record.sessionId }}</div>
                  </template>
                </a-table-column>
                <a-table-column title="评分" :width="150">
                  <template #cell="{ record }">
                    <a-rate :model-value="record.rating" readonly />
                  </template>
                </a-table-column>
                <a-table-column title="标签" :width="220">
                  <template #cell="{ record }">
                    <span v-for="t in record.tags" :key="t" class="chip">{{ t }}</span>
                    <span v-if="!record.tags.length" class="muted">—</span>
                  </template>
                </a-table-column>
                <a-table-column title="评价内容" data-index="comment">
                  <template #cell="{ record }">{{ record.comment || '—' }}</template>
                </a-table-column>
                <a-table-column title="提交时间" data-index="createdAt" :width="160" />
              </template>
            </a-table>
          </div>
        </a-tab-pane>
      </a-tabs>
    </div>

    <!-- 审批决策：驳回必须填写意见，结论与审批人写入审批单与审计 -->
    <a-modal
      v-model:visible="approvalVisible"
      :title="decisionApproved ? '通过审批' : '驳回审批'"
      :width="520"
      :ok-loading="deciding"
      :on-before-ok="submitDecision"
      :ok-text="decisionApproved ? '确认通过' : '确认驳回'"
      cancel-text="取消"
    >
      <div v-if="decisionRow" class="decision-target">
        <b>{{ decisionRow.targetName }}</b>
        <div class="small muted">
          {{ approvalTypeText(decisionRow.targetType) }} · {{ decisionRow.targetVersion || '—' }} · 申请人 {{ decisionRow.applicant }}
        </div>
      </div>
      <a-form :model="decisionForm" layout="vertical">
        <a-form-item :label="decisionApproved ? '审批意见（可选）' : '驳回意见（必填）'">
          <a-textarea
            v-model="decisionForm.opinion"
            :auto-size="{ minRows: 3, maxRows: 6 }"
            placeholder="填写审批结论；驳回时必须说明修改要求"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 会话抽屉：复用 AI 对话组件层（思考过程、引用来源、消息操作、附件、提示词只读） -->
    <a-drawer v-model:visible="chatVisible" :width="960" :footer="false" unmount-on-close>
      <template #title>
        <div class="row gap8">
          <icon-message /><b>{{ currentSession?.title || '会话' }}</b>
          <a-button
            v-if="currentSession && currentSession.status === '进行中'"
            size="mini" style="margin-left: auto" @click="closeSession(currentSession)"
          >结束会话</a-button>
        </div>
      </template>
      <div v-if="currentSession" class="chat-wrap">
        <AgentChatPanel
          :agent="currentAgent"
          :session-id="currentSession.id"
          :show-sessions="false"
          :user-name="userStore.name"
          @session-created="onSessionCreated"
        />
        <!-- 会话评价：提交后进入我的反馈，并回写智能体满意度 -->
        <div class="rate-box">
          <div class="row between">
            <b class="small">评价本次会话</b>
            <a-rate v-model="ratingValue" />
          </div>
          <a-input v-model="ratingComment" placeholder="可选：补充对回答质量的意见" allow-clear />
          <a-button size="small" type="primary" :loading="submittingFeedback" @click="submitFeedback">
            提交评价
          </a-button>
        </div>
      </div>
    </a-drawer>

    <!-- HITL 确认抽屉：展示 payload、风险、截止时间，意见随确认结果写入审计日志 -->
    <a-drawer v-model:visible="hitlVisible" :width="520" :footer="false">
      <template #title>
        <div class="row gap8"><icon-exclamation-circle /><b>人工确认</b></div>
      </template>
      <div v-if="currentHitl" class="hitl-detail">
        <div class="row between gap12">
          <b>{{ currentHitl.title }}</b>
          <span class="chip" :class="riskClass(currentHitl.risk)">{{ currentHitl.risk }}风险</span>
        </div>
        <div class="kv mt12">
          <div class="kv-row"><span>智能体</span><b>{{ currentHitl.agentName }}</b></div>
          <div class="kv-row"><span>所属工作流</span><b>{{ currentHitl.workflowName }}</b></div>
          <div class="kv-row"><span>申请人</span><b>{{ currentHitl.applicant }}</b></div>
          <div class="kv-row"><span>提交时间</span><b class="mono">{{ currentHitl.createdAt }}</b></div>
          <div class="kv-row"><span>截止时间</span><b class="mono" style="color: var(--danger)">{{ currentHitl.deadline }}</b></div>
        </div>
        <div class="notice danger mt12">
          <icon-exclamation-circle />
          请在截止时间前完成确认；驳回将终止后续动作并通知发起人，确认意见将写入审计日志。
        </div>
        <div class="payload-box">
          <div class="small muted">待确认内容（payload）</div>
          <p>{{ currentHitl.payload }}</p>
        </div>
        <a-textarea v-model="hitlOpinion" :rows="3" placeholder="填写确认意见（驳回时必填，将写入审计日志）" />
        <div class="hitl-actions">
          <a-button status="danger" :loading="hitlSubmitting" @click="decideHitlAction(false)">
            <template #icon><icon-close /></template>驳回
          </a-button>
          <a-button type="primary" :loading="hitlSubmitting" @click="decideHitlAction(true)">
            <template #icon><icon-check /></template>确认通过
          </a-button>
        </div>
      </div>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 我的工作
 * 用户场景：普通用户处理个人会话与待办；审批人/负责人处理审批与 HITL 高风险确认。
 * 开发逻辑：四类数据统一在 onMounted 并发拉取，指标卡由数据实时计算；
 * 所有写操作（发送消息、审批、确认）均调用 api 层并刷新对应列表，最后用 Message 反馈结果。
 */
import { computed, nextTick, onMounted, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconCheck, IconCheckSquare, IconClockCircle, IconClose, IconExclamationCircle,
  IconMessage, IconRefresh, IconSend, IconThunderbolt
} from '@arco-design/web-vue/es/icon'
import type { Agent, ApprovalTask, ChatSession, HitlTask, WorkTask } from '@/types'
import { api, type FeedbackStats, type FeedbackView } from '@/api'
import AgentChatPanel from '@/components/ai-chat/AgentChatPanel.vue'
import { useUserStore } from '@/stores/user'

const userStore = useUserStore()

const activeTab = ref('sessions')
const loading = ref(true)

const sessions = ref<ChatSession[]>([])
const tasks = ref<WorkTask[]>([])
const approvals = ref<ApprovalTask[]>([])
const hitlTasks = ref<HitlTask[]>([])
const feedbacks = ref<FeedbackView[]>([])
const feedbackStats = ref<FeedbackStats>({ total: 0, averageRating: 0, positive: 0, negative: 0, positiveRate: 0 })

// 会话评价：评分与意见，提交后刷新反馈列表
const ratingValue = ref(5)
const ratingComment = ref('')
const submittingFeedback = ref(false)

/** 指标卡：直接从列表计算，保证与下方表格一致 */
const activeSessions = computed(() => sessions.value.filter(s => s.status === '进行中').length)
const runningTasks = computed(() => tasks.value.filter(t => t.status === '运行中').length)
const pendingHitl = computed(() => hitlTasks.value.filter(h => h.status === '待确认'))
const pendingHitlCount = computed(() => pendingHitl.value.length)

/* ============ 我的审批 ============ */
const approvalScope = ref('pending')
/** 管理员：可审批全部待办，且允许自助审批本人发起的申请 */
const isAdmin = computed(() => userStore.role === 'admin')
const pendingApprovalCount = ref(0)
// 服务端分页与关键词检索
const approvalKeyword = ref('')
const approvalPage = ref(1)
const approvalPageSize = 10
const approvalTotal = ref(0)
const approvalEmptyText = computed(() => {
  const map: Record<string, string> = {
    pending: '暂无待我审批的发布申请',
    processed: '暂无已处理的审批记录',
    mine: '暂无我发起的审批申请'
  }
  return map[approvalScope.value] || '暂无审批事项'
})

function approvalTypeText(type: ApprovalTask['targetType']) {
  return type === 'AGENT' ? '智能体' : '工作流'
}

/** 审批列表：服务端分页 + 关键词检索；待办数量单独统计 */
async function loadApprovals() {
  const scope = approvalScope.value as 'pending' | 'processed' | 'mine'
  const keyword = approvalKeyword.value.trim()
  let records: ApprovalTask[] = []
  let total = 0
  if (scope === 'pending' && isAdmin.value) {
    // 管理员视角：后端「待我审批」会剔除本人提交的申请，这里本地合并「我发起的待审批」，
    // 保证管理员发起的流程同样在待办中出现（管理员具备自助审批权限）
    const [pendingPage, minePage] = await Promise.all([
      api.listApprovalsPage('pending', 1, 100, keyword),
      api.listApprovalsPage('mine', 1, 100, keyword)
    ])
    const merged = [...pendingPage.records]
    const seen = new Set(merged.map(a => a.id))
    minePage.records
      .filter(a => a.status === '待审批' && !seen.has(a.id))
      .forEach(a => merged.push(a))
    merged.sort((a, b) => b.createdAt.localeCompare(a.createdAt))
    total = merged.length
    const from = (approvalPage.value - 1) * approvalPageSize
    records = merged.slice(from, from + approvalPageSize)
    if (!keyword) pendingApprovalCount.value = total
  } else {
    const result = await api.listApprovalsPage(scope, approvalPage.value, approvalPageSize, keyword)
    records = result.records
    total = result.total
    pendingApprovalCount.value = scope === 'pending' && !keyword
      ? result.total
      : (await api.listApprovals('pending')).filter(a => a.status === '待审批').length
  }
  approvals.value = records
  approvalTotal.value = total
}

function onApprovalScopeChange() {
  approvalPage.value = 1
  loadApprovals()
}

function searchApprovals() {
  approvalPage.value = 1
  loadApprovals()
}

function onApprovalPageChange(page: number) {
  approvalPage.value = page
  loadApprovals()
}

/* ============ 会话抽屉 ============ */
const chatVisible = ref(false)
const currentSession = ref<ChatSession | null>(null)
const chatInput = ref('')
const sending = ref(false)
const chatScroll = ref<HTMLElement | null>(null)
/** 会话所属智能体：抽屉内对话需要智能体信息（提示词、推荐问题、模型） */
const currentAgent = ref<Agent | null>(null)

/* ============ HITL 确认抽屉 ============ */
const hitlVisible = ref(false)
const currentHitl = ref<HitlTask | null>(null)
const hitlOpinion = ref('')
const hitlSubmitting = ref(false)

function sessionClass(s: ChatSession['status']) {
  return s === '进行中' ? 'primary' : ''
}

function taskClass(s: WorkTask['status']) {
  const map: Record<WorkTask['status'], string> = {
    '运行中': 'primary', '待确认': 'warning', '成功': 'success', '失败': 'danger', '已取消': ''
  }
  return map[s]
}

function approvalClass(s: ApprovalTask['status']) {
  const map: Record<ApprovalTask['status'], string> = {
    '待审批': 'primary', '已通过': 'success', '已驳回': 'danger', '已撤回': ''
  }
  return map[s]
}

function riskClass(r: HitlTask['risk']) {
  const map: Record<HitlTask['risk'], string> = { '高': 'danger', '中': 'warning', '低': 'primary' }
  return map[r]
}

async function loadAll(showTip = false) {
  loading.value = true
  const [s, t, h] = await Promise.all([
    api.listSessions(),
    api.listTasks(),
    api.listHitl()
  ])
  sessions.value = s
  tasks.value = t
  hitlTasks.value = h
  const [fb, fs] = await Promise.all([api.listFeedback(), api.feedbackStats()])
  feedbacks.value = fb
  feedbackStats.value = fs
  await loadApprovals()

  loading.value = false
  if (showTip) Message.success('已刷新我的工作数据')
}

function refresh() {
  return loadAll(true)
}

function scrollChatToBottom() {
  if (chatScroll.value) chatScroll.value.scrollTop = chatScroll.value.scrollHeight
}

function openSession(row: ChatSession) {
  currentSession.value = row
  currentAgent.value = null
  chatVisible.value = true
  // 智能体信息异步补齐，未取到时对话面板按会话名降级展示
  if (row.agentId) {
    api.getAgent(row.agentId)
      .then(a => { if (currentSession.value?.id === row.id) currentAgent.value = a || null })
      .catch(() => { currentAgent.value = null })
  }
  Message.info(`已打开会话：${row.title}`)
}

/** 结束会话：保留消息记录，仅把状态置为已结束 */
async function closeSession(row: ChatSession) {
  try {
    const updated = await api.closeSession(row.id)
    sessions.value = await api.listSessions()
    if (currentSession.value?.id === updated.id) currentSession.value = updated
    Message.success('会话已结束')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '结束会话失败')
  }
}

/** 删除会话：二次确认后级联删除消息 */
function removeSession(row: ChatSession) {
  Modal.confirm({
    title: '删除会话',
    content: `确认删除「${row.title}」及其全部消息？删除后不可恢复。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        await api.deleteSession(row.id)
        if (currentSession.value?.id === row.id) {
          chatVisible.value = false
          currentSession.value = null
        }
        sessions.value = await api.listSessions()
        Message.success('会话已删除')
      } catch (e) {
        Message.error(e instanceof Error ? e.message : '删除会话失败')
      }
    }
  })
}

/** 抽屉内新会话创建后回写当前会话并刷新列表 */
function onSessionCreated(id: string) {
  chatVisible.value = true
  api.sessionDetail(id)
    .then(s => { currentSession.value = s })
    .catch(() => { /* 详情拉取失败不影响对话继续 */ })
  void api.listSessions().then(list => { sessions.value = list })
}

/** 提交会话评价：写入反馈中心并回写智能体满意度 */
async function submitFeedback() {
  const session = currentSession.value
  if (!session) return
  submittingFeedback.value = true
  try {
    await api.createFeedback({
      sessionId: session.id,
      rating: ratingValue.value,
      comment: ratingComment.value.trim() || undefined
    })
    ratingComment.value = ''
    const [fb, fs] = await Promise.all([api.listFeedback(), api.feedbackStats()])
    feedbacks.value = fb
    feedbackStats.value = fs
    Message.success('评价已提交，感谢反馈')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '提交评价失败')
  } finally {
    submittingFeedback.value = false
  }
}

/* ============ 审批决策 ============ */
const approvalVisible = ref(false)
const decisionRow = ref<ApprovalTask | null>(null)
const decisionApproved = ref(true)
const decisionForm = ref({ opinion: '' })
const deciding = ref(false)

function openDecision(row: ApprovalTask, approved: boolean) {
  decisionRow.value = row
  decisionApproved.value = approved
  decisionForm.value = { opinion: '' }
  approvalVisible.value = true
}

/** 通过 / 驳回：驳回意见必填；成功后刷新审批列表与待办数 */
async function submitDecision(): Promise<boolean> {
  const row = decisionRow.value
  if (!row) return false
  const opinion = decisionForm.value.opinion.trim()
  if (!decisionApproved.value && !opinion) {
    Message.warning('驳回时请填写审批意见')
    return false
  }
  deciding.value = true
  try {
    await api.decideApproval(row.id, decisionApproved.value ? 'approve' : 'reject', opinion)
    Message.success(decisionApproved.value ? '已通过审批，对象进入灰度' : '已驳回，对象退回草稿')
    approvalVisible.value = false
    await loadApprovals()
    return true
  } catch (error) {
    Message.error((error as Error).message || '审批提交失败')
    return false
  } finally {
    deciding.value = false
  }
}

/** 申请人撤回：对象退回草稿，审批单标记为已撤回 */
function withdrawApproval(row: ApprovalTask) {
  Modal.confirm({
    title: '撤回审批申请',
    content: `确认撤回《${row.targetName}》的审批申请？对象将退回草稿。`,
    okText: '撤回',
    cancelText: '取消',
    onOk: async () => {
      try {
        await api.withdrawApproval(row.id)
        Message.success('已撤回审批申请')
        await loadApprovals()
      } catch (error) {
        Message.error((error as Error).message || '撤回失败')
      }
    }
  })
}

function openHitl(row: HitlTask) {
  currentHitl.value = row
  hitlOpinion.value = ''
  hitlVisible.value = true
  Message.info(`已打开待确认事项：${row.title}`)
}

/** 确认 / 驳回 HITL：驳回必须填写意见，便于审计追责 */
async function decideHitlAction(approved: boolean) {
  const task = currentHitl.value
  if (!task || hitlSubmitting.value) return
  const opinion = hitlOpinion.value.trim()
  if (!approved && !opinion) {
    Message.warning('驳回时请填写意见，便于留痕追溯')
    return
  }
  hitlSubmitting.value = true
  try {
    // 待办统一走运行引擎：确认后流程从断点继续，驳回则终止
    hitlTasks.value = await api.decideHitl(task.id, approved, opinion)
    tasks.value = await api.listTasks()
    Message.success(approved ? '已确认通过，流程将继续执行' : '已驳回，已通知发起人')
  } catch (error) {
    Message.error((error as Error).message || '确认提交失败')
  } finally {
    hitlSubmitting.value = false
    hitlVisible.value = false
    currentHitl.value = null
    hitlOpinion.value = ''
  }
}

onMounted(() => loadAll())
</script>

<style scoped>
.work-panel { overflow: hidden; }
.work-tabs :deep(.arco-tabs-nav) { padding: 0 16px; }
.work-tabs :deep(.arco-tabs-content) { padding: 0 16px 16px; }
.tab-body { padding-top: 4px; }
.tab-count { margin-left: 4px; }
.approval-toolbar { margin-bottom: 12px; }
.decision-target {
  padding: 10px 12px; margin-bottom: 14px;
  background: var(--fill-1); border-radius: 8px;
}

/* 会话抽屉 */
.chat-wrap { display: flex; flex-direction: column; height: calc(100vh - 140px); }
.chat-meta {
  display: flex; align-items: center; justify-content: space-between; gap: 10px;
  padding-bottom: 10px; border-bottom: 1px solid var(--line-2);
}
.chat-body {
  flex: 1; min-height: 200px; overflow-y: auto;
  margin-top: 12px; padding: 10px; border-radius: 8px; background: var(--fill-1);
}
.msg { display: flex; flex-direction: column; margin-bottom: 14px; }
.msg.user { align-items: flex-end; }
.msg-role { font-size: 11px; color: var(--ink-3); margin-bottom: 4px; }
.msg-bubble {
  max-width: 88%; padding: 9px 12px; border-radius: 10px;
  background: var(--panel-bg); border: 1px solid var(--line);
  font-size: 12.5px; line-height: 1.7; white-space: pre-wrap; word-break: break-word;
}
.msg.user .msg-bubble { background: var(--brand); border-color: transparent; color: #fff; }
.msg-time { font-size: 10.5px; color: var(--ink-3); margin-top: 4px; }
.chat-input { padding-top: 10px; border-top: 1px solid var(--line-2); margin-top: 10px; }

/* HITL 卡片与抽屉 */
.hitl-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.hitl-card {
  border: 1px solid var(--line); border-radius: 10px;
  padding: 14px; cursor: pointer; transition: 0.18s; background: var(--panel-bg);
}
.hitl-card:hover { border-color: #f9b4a9; box-shadow: 0 6px 18px rgba(20, 32, 57, 0.07); }
.hitl-title { display: block; font-size: 13.5px; margin: 10px 0 4px; }
.hitl-payload {
  margin: 9px 0; font-size: 12px; line-height: 1.65; color: var(--ink-2);
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.hitl-foot { padding-top: 9px; border-top: 1px solid var(--line-2); }
.hitl-detail { font-size: 13px; }
.kv { border: 1px solid var(--line); border-radius: 8px; overflow: hidden; }
.kv-row {
  display: flex; align-items: center; justify-content: space-between; gap: 12px;
  padding: 8px 12px; font-size: 12.5px; border-bottom: 1px solid var(--line-2);
}
.kv-row:last-child { border-bottom: none; }
.kv-row > span { color: var(--ink-3); flex: 0 0 auto; }
.kv-row > b { font-weight: 500; text-align: right; word-break: break-all; }
.payload-box {
  margin: 12px 0; border: 1px solid var(--line); background: var(--fill-1);
  border-radius: 8px; padding: 10px 12px;
}
.payload-box p { margin-top: 6px; font-size: 12.5px; line-height: 1.7; color: var(--ink-1); }
.hitl-actions { display: flex; justify-content: flex-end; gap: 10px; margin-top: 16px; }

.feedback-stats { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; flex-wrap: wrap; }
.fb-stat { background: var(--fill-1); border-radius: 8px; padding: 8px 16px; display: flex; flex-direction: column; gap: 2px; }
.fb-stat span { font-size: 11px; color: var(--ink-3); }
.fb-stat b { font-size: 18px; }
.rate-box { display: flex; flex-direction: column; gap: 8px; margin-top: 12px; padding-top: 12px; border-top: 1px dashed var(--line-2); }
.feedback-box { padding: 40px 0; text-align: center; }

@media (max-width: 1100px) {
  .hitl-grid { grid-template-columns: 1fr; }
}
</style>
