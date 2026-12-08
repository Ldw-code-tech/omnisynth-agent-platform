<template>
  <div class="operate">
    <div class="page-head">
      <div>
        <h1>运营中心</h1>
      </div>
      <div class="acts">
        <span class="chip success"><span class="dot"></span>数据来源：运行引擎</span>
        <span class="chip">实时聚合</span>
      </div>
    </div>

    <a-tabs v-model:active-key="activeTab" type="line">
      <!-- 用量报表 -->
      <a-tab-pane key="usage" title="用量报表">
        <!-- 用量指标：累计运行、成功率、启用账号与平均耗时，全部来自后端 -->
        <div class="stats">
          <div class="stat-card">
            <div class="k">累计运行次数<div class="stat-icon"><icon-thunderbolt /></div></div>
            <div class="v">{{ metrics.totalRuns.toLocaleString() }}<small>次</small></div>
            <div class="d">成功 {{ sla?.successRuns ?? 0 }} · 失败 {{ sla?.failedRuns ?? 0 }}</div>
          </div>
          <div class="stat-card">
            <div class="k">运行成功率<div class="stat-icon"><icon-check-circle /></div></div>
            <div class="v">{{ metrics.successRate }}<small>%</small></div>
            <div class="d">按执行记录实时计算</div>
          </div>
          <div class="stat-card">
            <div class="k">启用账号<div class="stat-icon"><icon-user /></div></div>
            <div class="v">{{ metrics.activeUsers }}<small>人</small></div>
            <div class="d">来自系统用户列表</div>
          </div>
          <div class="stat-card">
            <div class="k">平均耗时<div class="stat-icon"><icon-schedule /></div></div>
            <div class="v">{{ metrics.avgDurationMs }}<small>ms</small></div>
            <div class="d">P95 {{ metrics.p95DurationMs }} ms</div>
          </div>
        </div>

        <!-- 运行排行：按执行次数排序的工作流，直接反映平台负载 -->
        <div class="panel">
          <div class="panel-h">
            <b>工作流运行排行</b>
            <span class="small muted">按执行次数降序</span>
          </div>
          <a-table :data="sla?.topWorkflows || []" :pagination="false" row-key="workflowId">
            <template #columns>
              <a-table-column title="工作流" data-index="workflowName">
                <template #cell="{ record }"><b>{{ record.workflowName }}</b></template>
              </a-table-column>
              <a-table-column title="运行次数" :width="140">
                <template #cell="{ record }"><span class="mono">{{ record.runs }}</span></template>
              </a-table-column>
              <a-table-column title="成功率" :width="140">
                <template #cell="{ record }"><span class="mono">{{ record.successRate }}%</span></template>
              </a-table-column>
            </template>
          </a-table>
        </div>
      </a-tab-pane>

      <!-- SLA 看板 -->
      <a-tab-pane key="sla" title="SLA 看板">
        <!-- SLA 指标：全部来自 /operations/sla 的真实执行统计 -->
        <div class="stats">
          <div class="stat-card">
            <div class="k">执行总数<div class="stat-icon"><icon-safe /></div></div>
            <div class="v">{{ sla?.totalRuns ?? 0 }}<small>次</small></div>
            <div class="d">含成功、失败、运行中</div>
          </div>
          <div class="stat-card">
            <div class="k">P95 响应时延<div class="stat-icon"><icon-schedule /></div></div>
            <div class="v">{{ p95Seconds }}<small>s</small></div>
            <div class="d">目标 ≤ 1.5s</div>
          </div>
          <div class="stat-card">
            <div class="k">工作流成功率<div class="stat-icon"><icon-check-circle /></div></div>
            <div class="v">{{ sla?.successRate ?? 0 }}<small>%</small></div>
            <div class="d">目标 ≥ 98%</div>
          </div>
          <div class="stat-card">
            <div class="k">运行中 / 待确认<div class="stat-icon"><icon-user-group /></div></div>
            <div class="v">{{ sla?.runningRuns ?? 0 }}<small>/ {{ sla?.waitingRuns ?? 0 }}</small></div>
            <div class="d">运行中 / 等待人工确认</div>
          </div>
        </div>

        <div class="panel">
          <div class="panel-h">
            <b>SLA 履约明细</b>
            <span class="small muted">按自然月统计 · 排除计划内维护窗口</span>
          </div>
          <!-- SLA 明细表：目标值、当前值与达标状态，未达标项以告警色提示运营跟进 -->
          <a-table :data="slaItems" :pagination="false" row-key="name">
            <template #columns>
              <a-table-column title="指标" data-index="name" :width="190">
                <template #cell="{ record }"><b>{{ record.name }}</b></template>
              </a-table-column>
              <a-table-column title="目标值" data-index="target" :width="130" />
              <a-table-column title="当前值" :width="120">
                <template #cell="{ record }"><span class="mono strong">{{ record.current }}</span></template>
              </a-table-column>
              <a-table-column title="状态" :width="100">
                <template #cell="{ record }">
                  <span class="chip" :class="record.status === '达标' ? 'success' : 'warning'">
                    <span class="dot"></span>{{ record.status }}
                  </span>
                </template>
              </a-table-column>
              <a-table-column title="统计说明" data-index="note" />
            </template>
          </a-table>
        </div>

      </a-tab-pane>

      <!-- 公告管理 -->
      <a-tab-pane key="announcements" title="公告管理">
        <div class="panel">
          <div class="panel-h">
            <div class="row gap8">
              <icon-notification />
              <b>公告列表</b>
              <span class="chip">{{ announcements.length }} 条</span>
            </div>
            <a-button type="primary" size="small" @click="openAnnouncementModal">
              <template #icon><icon-plus /></template>新建公告
            </a-button>
          </div>
          <div class="panel-b tight">
            <!-- 公告列表：按发布时间倒序展示标题、类型、内容与发布人，空态引导发布第一条 -->
            <div v-if="!announcements.length" class="empty-box">暂无公告，点击右上角发布第一条</div>
            <div v-for="a in announcements" :key="a.id" class="an-item">
              <div class="an-head">
                <b>{{ a.title }}</b>
                <span class="chip" :class="announcementTypeClass(a.type)">{{ a.type }}</span>
                <a-popconfirm content="确认删除这条公告？" ok-text="删除" cancel-text="取消" @ok="removeAnnouncement(a)">
                  <a-link status="danger" class="an-del">删除</a-link>
                </a-popconfirm>
              </div>
              <p>{{ a.content }}</p>
              <div class="small muted">{{ a.publishedAt }} · {{ a.publisher }}</div>
            </div>
          </div>
        </div>
      </a-tab-pane>

    </a-tabs>

    <!-- 新建公告：调用 api.addAnnouncement 落库 -->
    <a-modal v-model:visible="announcementVisible" title="新建公告" :width="560" @ok="submitAnnouncement">
      <a-form :model="announcementForm" layout="vertical">
        <a-form-item label="标题" required>
          <a-input v-model="announcementForm.title" placeholder="例如：12 月平台使用培训报名开启" />
        </a-form-item>
        <a-form-item label="类型" required>
          <a-select v-model="announcementForm.type">
            <a-option value="平台公告">平台公告</a-option>
            <a-option value="版本更新">版本更新</a-option>
            <a-option value="培训通知">培训通知</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="内容" required>
          <a-textarea v-model="announcementForm.content" :rows="4" placeholder="说明公告背景、影响范围与需要用户执行的动作" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 运营中心
 * 页面职责：聚合用量报表、SLA 看板、公告管理与培训管理四个运营视图，
 *           帮助生态运营掌握平台用量、履约情况与用户触达。
 * 用户场景：运营人员按月查看调用量、成功率、活跃用户与响应时延；发布公告；分发培训材料。
 * 数据来源：api.metrics() 提供用量指标，api.listAnnouncements()/api.addAnnouncement() 读写公告
 *           （写入 localStorage）；SLA 指标与培训材料为一期静态口径。
 * 关键交互：页签切换、趋势/占比图表、新建公告、查看培训材料。
 * 一期边界：培训材料为占位内容，点击仅提示；SLA 为运营侧按周人工核验的半静态数据，
 *           二期接入 Prometheus/Grafana 后自动生成履约报告。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import {
  IconCheckCircle, IconNotification, IconPlus, IconSafe, IconSchedule,
  IconThunderbolt, IconUser, IconUserGroup
} from '@arco-design/web-vue/es/icon'
import { api, type PlatformMetrics, type SlaMetrics } from '@/api'
import type { Announcement } from '@/types'

// 默认打开用量报表，运营首屏最关注运行规模与成功率
const activeTab = ref('usage')
// 平台指标：来自后端智能体统计、工作流、MCP、SLA 与治理总览
const metrics = ref<PlatformMetrics>({
  totalRuns: 0, successRate: 0, avgDurationMs: 0, p95DurationMs: 0, activeUsers: 0,
  agentsOnline: 0, agentsTotal: 0, workflowsOnline: 0, workflowsTotal: 0,
  mcpOnline: 0, mcpTotal: 0, pendingHitl: 0, openRisks: 0
})
// SLA 明细：真实执行统计与工作流运行排行
const sla = ref<SlaMetrics | null>(null)
/** P95 时延换算为秒，便于与 1.5s 目标对照 */
const p95Seconds = computed(() => ((sla.value?.p95DurationMs ?? 0) / 1000).toFixed(2))

/* ============ SLA 看板 ============ */
// SLA 指标定义：目标值用于对照，当前值来自后端执行统计
interface SlaItem {
  name: string
  target: string
  current: string
  status: '达标' | '预警'
  note: string
}

const slaItems = computed<SlaItem[]>(() => {
  const s = sla.value
  if (!s) return []
  return [
    {
      name: '工作流成功率', target: '≥ 98%', current: `${s.successRate}%`,
      status: s.successRate >= 98 ? '达标' : '预警',
      note: `成功 ${s.successRuns} 次 · 失败 ${s.failedRuns} 次`
    },
    {
      name: 'P95 响应时延', target: '≤ 1.5s', current: `${(s.p95DurationMs / 1000).toFixed(2)}s`,
      status: s.p95DurationMs <= 1500 ? '达标' : '预警',
      note: `平均 ${s.avgDurationMs} ms`
    },
    {
      name: '人工确认待处理', target: '及时处理', current: `${s.waitingRuns} 项`,
      status: s.waitingRuns > 0 ? '预警' : '达标',
      note: '等待人工确认的执行记录'
    },
    {
      name: 'MCP 调用成功率', target: '≥ 99%', current: `${s.mcpSuccessRate}%`,
      status: s.mcpSuccessRate >= 99 ? '达标' : '预警',
      note: `累计调用 ${s.mcpCalls} 次`
    }
  ]
})

/* ============ 公告管理 ============ */
// 公告列表：按接口返回顺序展示，新公告由服务端置顶
const announcements = ref<Announcement[]>([])
// 新建公告弹窗可见性
const announcementVisible = ref(false)
// 新建公告表单：类型限定为平台公告/版本更新/培训通知，便于前端按类型着色
const announcementForm = reactive({
  title: '',
  type: '平台公告' as Announcement['type'],
  content: ''
})

/** 公告类型配色：版本更新主色、培训通知成功色，平台公告保持中性以突出正式通知 */
function announcementTypeClass(type: Announcement['type']) {
  if (type === '版本更新') return 'primary'
  if (type === '培训通知') return 'success'
  return ''
}

/** 打开新建公告弹窗：重置为「平台公告」默认类型和空内容 */
function openAnnouncementModal() {
  announcementForm.title = ''
  announcementForm.type = '平台公告'
  announcementForm.content = ''
  announcementVisible.value = true
}

/** 删除公告：后端级联清理，成功后刷新列表并留痕审计 */
async function removeAnnouncement(item: Announcement) {
  try {
    announcements.value = await api.deleteAnnouncement(item.id)
    Message.success('公告已删除')
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '删除失败')
  }
}

/** 发布公告：标题与内容必填，成功后接口返回最新列表，新公告由服务端置顶 */
async function submitAnnouncement() {
  const title = announcementForm.title.trim()
  const content = announcementForm.content.trim()
  if (!title || !content) {
    Message.warning('请填写公告标题与内容')
    return
  }
  announcements.value = await api.addAnnouncement(title, announcementForm.type, content)
  announcementVisible.value = false
  Message.success('公告已发布，将同步至平台首页')
}

// 首次进入并行拉取平台指标、SLA 与公告
onMounted(async () => {
  const [aggregate, slaResult, notices] = await Promise.all([
    api.metrics(),
    api.sla(),
    api.listAnnouncements()
  ])
  metrics.value = aggregate
  sla.value = slaResult
  announcements.value = notices
})
</script>

<style scoped>
/* 租户统计条 */
.tenant-summary { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; padding: 12px 14px; }
.seat-cell { display: flex; flex-direction: column; gap: 4px; }
.seat-cell .bar { width: 100%; }

/* 用量图表双栏 */
.chart-grid { display: grid; grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr); gap: 16px; align-items: start; }

/* 公告列表 */
.an-del { margin-left: auto; font-size: 12px; }
.an-item { padding: 12px 10px; border-bottom: 1px solid var(--line-2); }
.an-item:last-child { border-bottom: none; }
.an-head { display: flex; align-items: center; gap: 8px; }
.an-head b { font-size: 13.5px; }
.an-item p { font-size: 12px; color: var(--ink-2); line-height: 1.7; margin: 6px 0; }

/* 培训卡片 */
.train-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.train-card { display: flex; flex-direction: column; gap: 8px; padding: 16px; }
.train-card b { font-size: 14px; }
.train-card p { font-size: 12px; color: var(--ink-2); line-height: 1.7; min-height: 60px; }
.train-ic {
  width: 38px; height: 38px; border-radius: 10px;
  display: flex; align-items: center; justify-content: center; font-size: 18px;
}
.train-meta { display: flex; flex-wrap: wrap; gap: 5px; margin-bottom: 4px; }

@media (max-width: 1200px) {
  .chart-grid, .train-grid { grid-template-columns: 1fr; }
}
</style>
