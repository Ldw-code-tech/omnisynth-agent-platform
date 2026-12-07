<template>
  <div class="developer">
    <div class="page-head">
      <div>
        <h1>开发者中心</h1>
        <div class="desc">第三方智能体纳管与准入审核 · 规范接入、灰度上架、全程留痕</div>
      </div>
      <div class="acts">
        <span class="chip primary">PRD 4.2.11</span>
        <span class="chip">一期 · 纳管视图</span>
      </div>
    </div>

    <div class="notice info">
      <icon-info-circle />
      <span>
        <b>一期边界：</b>开发者中心仅提供第三方智能体纳管视图与审核入口；
        开发者注册、沙箱环境、计量计费、分润结算属于三期能力，本期不开放。
      </span>
    </div>

    <!-- 指标卡：接入应用、待审核、灰度上架与平均成功率，反映第三方生态的接入与运行质量 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">接入应用<div class="stat-icon"><icon-apps /></div></div>
        <div class="v">{{ devApps.length }}<small>个</small></div>
        <div class="d">覆盖 3 家已认证开发者</div>
      </div>
      <div class="stat-card">
        <div class="k">待审核<div class="stat-icon"><icon-exclamation-circle /></div></div>
        <div class="v">{{ pendingCount }}<small>个</small></div>
        <div class="d" style="color: var(--warning)">需在 2 个工作日内处理</div>
      </div>
      <div class="stat-card">
        <div class="k">灰度上架<div class="stat-icon"><icon-thunderbolt /></div></div>
        <div class="v">{{ grayCount }}<small>个</small></div>
        <div class="d">按 10% 流量灰度观察</div>
      </div>
      <div class="stat-card">
        <div class="k">平均成功率<div class="stat-icon"><icon-check-circle /></div></div>
        <div class="v">{{ avgSuccess }}<small>%</small></div>
        <div class="d">仅统计有调用记录的应用</div>
      </div>
    </div>

    <div class="panel">
      <div class="panel-h">
        <div class="row gap8">
          <b>开发者应用</b>
          <span class="chip">{{ devApps.length }} 个应用</span>
          <span class="chip warning">{{ pendingCount }} 个待审核</span>
        </div>
        <span class="small muted">审核结论将同步至应用状态与审计日志</span>
      </div>
      <!-- 应用表：资质、接入协议与运行指标；仅待审核应用显示通过/驳回操作 -->
      <a-table :data="devApps" :pagination="false" row-key="id">
        <template #columns>
          <a-table-column title="应用名" :width="200">
            <template #cell="{ record }">
              <b>{{ record.name }}</b>
              <div class="small muted mono">{{ record.id }}</div>
            </template>
          </a-table-column>
          <a-table-column title="开发者" data-index="developer" :width="120" />
          <a-table-column title="资质" :width="100">
            <template #cell="{ record }">
              <span class="chip" :class="certClass(record.certStatus)">{{ record.certStatus }}</span>
            </template>
          </a-table-column>
          <a-table-column title="接入协议" :width="120">
            <template #cell="{ record }"><span class="chip cyan">{{ record.protocol }}</span></template>
          </a-table-column>
          <a-table-column title="状态" :width="100">
            <template #cell="{ record }">
              <span class="chip" :class="appStatusClass(record.status)">
                <span class="dot"></span>{{ record.status }}
              </span>
            </template>
          </a-table-column>
          <a-table-column title="调用量" :width="100">
            <template #cell="{ record }"><span class="mono">{{ record.calls.toLocaleString() }}</span></template>
          </a-table-column>
          <a-table-column title="成功率" :width="90">
            <template #cell="{ record }">
              <span class="mono">{{ record.successRate ? record.successRate + '%' : '—' }}</span>
            </template>
          </a-table-column>
          <a-table-column title="提交时间" data-index="submittedAt" :width="110" />
          <a-table-column title="操作" :width="130">
            <template #cell="{ record }">
              <div v-if="record.status === '待审核'" class="row gap4">
                <a-button size="mini" type="primary" @click="review(record, true)">通过</a-button>
                <a-button size="mini" status="danger" @click="review(record, false)">驳回</a-button>
              </div>
              <span v-else class="small muted">已处理</span>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <div class="dev-info-grid mt16">
      <!-- 接入协议：四形态说明 -->
      <div class="panel">
        <div class="panel-h">
          <b>接入协议（四形态）</b>
          <span class="small muted">按能力形态选择，统一经网关鉴权</span>
        </div>
        <div class="panel-b protocol-grid">
          <div v-for="p in PROTOCOLS" :key="p.name" class="protocol-card">
            <div class="protocol-head">
              <div class="protocol-ic"><component :is="p.icon" /></div>
              <b>{{ p.name }}</b>
            </div>
            <p>{{ p.desc }}</p>
            <span class="small muted">{{ p.scene }}</span>
          </div>
        </div>
      </div>

      <!-- Agent Card 必填项 -->
      <div class="panel">
        <div class="panel-h">
          <b>Agent Card 必填项</b>
          <span class="chip">{{ AGENT_CARD_FIELDS.length }} 项</span>
        </div>
        <div class="panel-b tight">
          <div v-for="f in AGENT_CARD_FIELDS" :key="f.key" class="card-field">
            <span class="mono card-key">{{ f.key }}</span>
            <span class="card-desc">{{ f.desc }}</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 能力路线图 -->
    <div class="panel mt16">
      <div class="panel-h">
        <b>能力路线图</b>
        <span class="small muted">一期纳管 → 二期打磨 → 三期开放生态</span>
      </div>
      <div class="panel-b">
        <a-timeline>
          <a-timeline-item
            v-for="r in ROADMAP"
            :key="r.phase"
            :label="r.time"
            :dot-color="r.dotColor"
          >
            <div class="road-item">
              <div class="row gap8">
                <b>{{ r.phase }}</b>
                <span class="chip" :class="r.chipCls">{{ r.state }}</span>
              </div>
              <div class="small muted">{{ r.title }}</div>
              <div class="road-tags">
                <span v-for="i in r.items" :key="i" class="chip">{{ i }}</span>
              </div>
            </div>
          </a-timeline-item>
        </a-timeline>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 开发者中心
 * 页面职责：纳管第三方智能体应用，提供准入审核入口，并说明四类接入协议、Agent Card 必填项
 *           与一期到三期的能力路线图。
 * 用户场景：生态运营查看应用接入与运行情况，处理待审核应用；开发者对照规范准备接入材料。
 * 数据来源：api.listDevApps() 读取应用清单，api.reviewDevApp() 提交审核结论并返回最新列表；
 *           指标卡由应用数据实时聚合，协议与路线图为静态规范内容。
 * 关键交互：应用表格审核（通过进入灰度上架 / 驳回下架）、协议与 Agent Card 规范浏览、路线图查看。
 * 一期边界：只做纳管与审核，不提供开发者注册、沙箱环境、计量计费、分润结算（PRD 4.2.11 三期能力）。
 */
import { computed, onMounted, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import {
  IconApps, IconCheckCircle, IconCode, IconExclamationCircle, IconInfoCircle,
  IconLink, IconNotification, IconThunderbolt, IconTool
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { DeveloperApp } from '@/types'

// 第三方应用全量清单：指标卡、表格与审核操作均基于该数据
const devApps = ref<DeveloperApp[]>([])

// 待审核数：驱动指标卡与表格头角标，提醒运营在 SLA 内处理
const pendingCount = computed(() => devApps.value.filter(a => a.status === '待审核').length)
// 灰度上架数：反映已通过审核但仍按流量放量观察的应用规模
const grayCount = computed(() => devApps.value.filter(a => a.status === '灰度上架').length)
/** 平均成功率：仅统计有调用记录的应用，避免新接入应用的 0% 拉低均值 */
const avgSuccess = computed(() => {
  const list = devApps.value.filter(a => a.successRate > 0)
  if (!list.length) return 0
  const total = list.reduce((sum, a) => sum + a.successRate, 0)
  return Math.round((total / list.length) * 10) / 10
})

/** 资质状态配色：已认证安全、审核中告警，未认证保持中性 */
function certClass(status: DeveloperApp['certStatus']) {
  if (status === '已认证') return 'success'
  if (status === '审核中') return 'warning'
  return ''
}

/** 应用状态配色：已上架成功、灰度上架告警、待审核主色，已下架保持中性 */
function appStatusClass(status: DeveloperApp['status']) {
  if (status === '已上架') return 'success'
  if (status === '灰度上架') return 'warning'
  if (status === '待审核') return 'primary'
  return ''
}

/** 审核：通过进入灰度上架，驳回则下架并等待补充材料 */
async function review(app: DeveloperApp, pass: boolean) {
  // 审核结论由接口统一落库：通过 → 灰度上架并标记已认证，驳回 → 已下架等待补材料
  devApps.value = await api.reviewDevApp(app.id, pass)
  Message.success(
    pass ? `「${app.name}」已通过审核，进入灰度上架` : `「${app.name}」已驳回，请开发者补充资质材料`
  )
}

// 四类接入协议：覆盖同步调用、工具编排、事件回调与端侧嵌入，均需经网关统一鉴权
const PROTOCOLS = [
  {
    name: 'API',
    desc: '基于 REST / OpenAPI 的同步调用，适合将存量系统能力快速封装为智能体工具。',
    scene: '适合：查数据、下单、状态同步',
    icon: IconCode
  },
  {
    name: 'MCP Server',
    desc: '以 MCP 工具形式注册，平台统一发现、鉴权与调用编排，工具能力可被多个智能体复用。',
    scene: '适合：多工具组合、跨系统编排',
    icon: IconLink
  },
  {
    name: 'WebHook',
    desc: '事件回调接入，外部系统变化可触发平台工作流，结果异步回写业务系统。',
    scene: '适合：事件通知、异步任务',
    icon: IconNotification
  },
  {
    name: 'SDK',
    desc: '轻量客户端接入，支持在业务前端嵌入智能体会话或调用平台开放能力。',
    scene: '适合：前端嵌入、端侧集成',
    icon: IconTool
  }
]

// Agent Card 必填项：定义第三方智能体登记与审核时需要核验的最小信息集
const AGENT_CARD_FIELDS = [
  { key: 'name', desc: '智能体名称与一句话简介' },
  { key: 'protocol', desc: '接入协议：API / MCP Server / WebHook / SDK' },
  { key: 'endpoint', desc: '服务地址或 MCP 服务标识' },
  { key: 'auth', desc: '鉴权方式、密钥轮换周期' },
  { key: 'owner', desc: '开发者主体、资质与联系人' },
  { key: 'dataLevel', desc: '数据分级与可见范围' },
  { key: 'hitl', desc: '高风险动作人工确认声明' },
  { key: 'version', desc: '版本号与变更记录' }
]

// 路线图节点：阶段、时间、能力项与状态配色，用于向开发者和运营同步开放节奏
interface RoadmapItem {
  phase: string
  time: string
  title: string
  state: string
  chipCls: string
  dotColor: string
  items: string[]
}

// 三期路线：一期纳管已交付，二期增强审核与观测，三期才开放注册、沙箱、计费与分润
const ROADMAP: RoadmapItem[] = [
  {
    phase: '一期',
    time: '2026 Q4',
    title: '第三方智能体纳管与准入审核',
    state: '已交付',
    chipCls: 'success',
    dotColor: '#00b42a',
    items: ['应用纳管视图', '准入审核入口', 'Agent Card 登记', '四类接入协议']
  },
  {
    phase: '二期',
    time: '2027 H1',
    title: '审核流程与运行观测增强',
    state: '规划中',
    chipCls: 'primary',
    dotColor: '#165dff',
    items: ['审核工作流自动化', '运行质量看板', '协议适配器扩展']
  },
  {
    phase: '三期',
    time: '2027 H2',
    title: '开发者生态开放',
    state: '规划中',
    chipCls: '',
    dotColor: '#c9cdd4',
    items: ['开发者注册', '沙箱环境', '计量计费', '分润结算']
  }
]

// 首次进入拉取第三方应用清单，指标卡与表格均基于该结果计算
onMounted(async () => {
  devApps.value = await api.listDevApps()
})
</script>

<style scoped>
/* 应用表格下方的规范说明双栏 */
.dev-info-grid { display: grid; grid-template-columns: minmax(0, 1.3fr) minmax(0, 1fr); gap: 16px; align-items: start; }

/* 接入协议 */
.protocol-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.protocol-card { border: 1px solid var(--line-2); border-radius: 8px; padding: 12px 13px; }
.protocol-head { display: flex; align-items: center; gap: 8px; }
.protocol-head b { font-size: 13px; }
.protocol-ic {
  width: 28px; height: 28px; border-radius: 8px;
  display: flex; align-items: center; justify-content: center;
  background: var(--brand-bg); color: var(--brand); font-size: 14px;
}
.protocol-card p { font-size: 11.5px; color: var(--ink-2); line-height: 1.7; margin: 8px 0 6px; }

/* Agent Card 字段 */
.card-field {
  display: flex; align-items: flex-start; gap: 10px;
  padding: 8px 6px; border-bottom: 1px solid var(--line-2); font-size: 12px;
}
.card-field:last-child { border-bottom: none; }
.card-key { flex: 0 0 86px; color: var(--brand); font-size: 11.5px; }
.card-desc { color: var(--ink-2); line-height: 1.6; }

/* 路线图 */
.road-item { padding-bottom: 6px; }
.road-item b { font-size: 13.5px; }
.road-tags { display: flex; flex-wrap: wrap; gap: 5px; margin-top: 8px; }

@media (max-width: 1200px) {
  .dev-info-grid, .protocol-grid { grid-template-columns: 1fr; }
}
</style>
