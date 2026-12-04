<template>
  <div class="operate">
    <div class="page-head">
      <div>
        <h1>运营中心</h1>
        <div class="desc">租户经营 · 用量洞察 · SLA 履约 · 公告触达 · 培训赋能</div>
      </div>
      <div class="acts">
        <span class="chip success"><span class="dot"></span>平台运行平稳</span>
        <span class="chip">统计口径：2026 年 12 月</span>
      </div>
    </div>

    <a-tabs v-model:active-key="activeTab" type="line">
      <!-- 租户管理 -->
      <a-tab-pane key="tenants" title="租户管理">
        <div class="panel mb16">
          <div class="panel-b tenant-summary">
            <span class="chip primary">{{ tenants.length }} 个租户</span>
            <span class="chip success">{{ activeTenantCount }} 个正常</span>
            <span class="chip warning">{{ expiringCount }} 个即将到期</span>
            <span class="chip danger">{{ disabledCount }} 个已停用</span>
            <span class="small muted" style="margin-left: auto">席位与调用量按当前账期统计</span>
          </div>
        </div>

        <div class="panel">
          <a-table :data="tenants" :pagination="false" row-key="id">
            <template #columns>
              <a-table-column title="租户" :width="210">
                <template #cell="{ record }">
                  <b>{{ record.name }}</b>
                  <div class="small muted mono">{{ record.id }}</div>
                </template>
              </a-table-column>
              <a-table-column title="套餐" :width="110">
                <template #cell="{ record }"><span class="chip primary">{{ record.plan }}</span></template>
              </a-table-column>
              <a-table-column title="席位使用" :width="210">
                <template #cell="{ record }">
                  <div class="seat-cell">
                    <div class="bar">
                      <i :style="{ width: seatPct(record) + '%', background: seatColor(record) }"></i>
                    </div>
                    <span class="small muted">{{ record.usedSeats }} / {{ record.seats }}（{{ seatPct(record) }}%）</span>
                  </div>
                </template>
              </a-table-column>
              <a-table-column title="调用量" :width="130">
                <template #cell="{ record }"><span class="mono">{{ record.calls.toLocaleString() }}</span></template>
              </a-table-column>
              <a-table-column title="状态" :width="110">
                <template #cell="{ record }">
                  <span class="chip" :class="tenantStatusClass(record.status)">
                    <span class="dot"></span>{{ record.status }}
                  </span>
                </template>
              </a-table-column>
              <a-table-column title="到期日" data-index="expireAt" :width="120" />
              <a-table-column title="操作" :width="100">
                <template #cell="{ record }">
                  <a-button
                    size="mini"
                    :status="record.status === '已停用' ? 'success' : 'danger'"
                    @click="toggleTenant(record.id)"
                  >
                    {{ record.status === '已停用' ? '启用' : '停用' }}
                  </a-button>
                </template>
              </a-table-column>
            </template>
          </a-table>
        </div>
      </a-tab-pane>

      <!-- 用量报表 -->
      <a-tab-pane key="usage" title="用量报表">
        <div class="stats">
          <div class="stat-card">
            <div class="k">本月调用量<div class="stat-icon"><icon-thunderbolt /></div></div>
            <div class="v">{{ metrics.callsThisMonth.toLocaleString() }}<small>次</small></div>
            <div class="d">较上月 +18.6%</div>
          </div>
          <div class="stat-card">
            <div class="k">平均成功率<div class="stat-icon"><icon-check-circle /></div></div>
            <div class="v">{{ metrics.successRate }}<small>%</small></div>
            <div class="d">环比持平 · 达标</div>
          </div>
          <div class="stat-card">
            <div class="k">活跃用户<div class="stat-icon"><icon-user /></div></div>
            <div class="v">{{ metrics.activeUsers }}<small>人</small></div>
            <div class="d">占已开通席位 77%</div>
          </div>
          <div class="stat-card">
            <div class="k">平均响应时延<div class="stat-icon"><icon-schedule /></div></div>
            <div class="v">{{ metrics.avgLatency }}<small>ms</small></div>
            <div class="d">P95 时延见 SLA 看板</div>
          </div>
        </div>

        <div class="chart-grid">
          <div class="panel">
            <div class="panel-h">
              <b>近 7 日调用趋势</b>
              <span class="small muted">数据来源：运行引擎 / OpenTelemetry</span>
            </div>
            <div class="panel-b">
              <BaseChart :option="usageTrendOption" height="260px" />
            </div>
          </div>
          <div class="panel">
            <div class="panel-h">
              <b>业务域调用分布</b>
              <span class="small muted">按调用次数占比</span>
            </div>
            <div class="panel-b">
              <BaseChart :option="domainPieOption" height="260px" />
            </div>
          </div>
        </div>
      </a-tab-pane>

      <!-- SLA 看板 -->
      <a-tab-pane key="sla" title="SLA 看板">
        <div class="stats">
          <div class="stat-card">
            <div class="k">平台可用性<div class="stat-icon"><icon-safe /></div></div>
            <div class="v">99.95<small>%</small></div>
            <div class="d">目标 ≥ 99.9%</div>
          </div>
          <div class="stat-card">
            <div class="k">P95 响应时延<div class="stat-icon"><icon-schedule /></div></div>
            <div class="v">1.2<small>s</small></div>
            <div class="d">目标 ≤ 1.5s</div>
          </div>
          <div class="stat-card">
            <div class="k">工作流成功率<div class="stat-icon"><icon-check-circle /></div></div>
            <div class="v">98.6<small>%</small></div>
            <div class="d">目标 ≥ 98%</div>
          </div>
          <div class="stat-card">
            <div class="k">人工确认率<div class="stat-icon"><icon-user-group /></div></div>
            <div class="v">100<small>%</small></div>
            <div class="d">高风险动作全覆盖</div>
          </div>
        </div>

        <div class="panel">
          <div class="panel-h">
            <b>SLA 履约明细</b>
            <span class="small muted">按自然月统计 · 排除计划内维护窗口</span>
          </div>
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

        <div class="notice info mt16">
          <icon-info-circle />
          一期 SLA 由运营侧按周人工核验；二期接入 Prometheus / Grafana 实时指标后，将自动生成月度履约报告并推送租户管理员。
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
            <div v-if="!announcements.length" class="empty-box">暂无公告，点击右上角发布第一条</div>
            <div v-for="a in announcements" :key="a.id" class="an-item">
              <div class="an-head">
                <b>{{ a.title }}</b>
                <span class="chip" :class="announcementTypeClass(a.type)">{{ a.type }}</span>
              </div>
              <p>{{ a.content }}</p>
              <div class="small muted">{{ a.publishedAt }} · {{ a.publisher }}</div>
            </div>
          </div>
        </div>
      </a-tab-pane>

      <!-- 培训管理 -->
      <a-tab-pane key="training" title="培训管理">
        <div class="notice info">
          <icon-info-circle />
          培训材料面向业务骨干与开发者，一期以文档 + 回放形式沉淀，二期接入课程中心与学时统计。
        </div>
        <div class="train-grid">
          <div v-for="t in TRAININGS" :key="t.title" class="panel train-card">
            <div class="train-ic" :style="{ background: t.bg, color: t.color }">
              <component :is="t.icon" />
            </div>
            <b>{{ t.title }}</b>
            <p>{{ t.desc }}</p>
            <div class="train-meta">
              <span class="chip">{{ t.duration }}</span>
              <span class="chip">{{ t.form }}</span>
              <span class="chip">{{ t.audience }}</span>
            </div>
            <a-button size="small" long @click="viewTraining(t.title)">
              <template #icon><icon-play-arrow /></template>查看
            </a-button>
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
 * 用户场景：生态运营在同一页面管理租户、查看用量与 SLA、发布公告、分发培训材料。
 * 开发逻辑：租户/公告通过 api 读写并持久化到 localStorage；用量与 SLA 指标来自
 * api.metrics 与运营侧静态口径，图表统一使用 BaseChart。
 * 一期边界：培训材料为占位内容，点击查看仅提示；SLA 为人工核验的半静态数据。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import type { EChartsOption } from 'echarts'
import {
  IconBook, IconBranch, IconCheckCircle, IconInfoCircle, IconNotification,
  IconPlayArrow, IconPlus, IconSafe, IconSchedule, IconThunderbolt, IconUser, IconUserGroup
} from '@arco-design/web-vue/es/icon'
import BaseChart from '@/components/BaseChart.vue'
import { api } from '@/api'
import type { Announcement, Tenant } from '@/types'

const activeTab = ref('tenants')
const metrics = api.metrics()

/* ============ 租户管理 ============ */
const tenants = ref<Tenant[]>([])

const activeTenantCount = computed(() => tenants.value.filter(t => t.status === '正常').length)
const expiringCount = computed(() => tenants.value.filter(t => t.status === '即将到期').length)
const disabledCount = computed(() => tenants.value.filter(t => t.status === '已停用').length)

function seatPct(t: Tenant) {
  if (!t.seats) return 0
  return Math.min(100, Math.round((t.usedSeats / t.seats) * 100))
}

function seatColor(t: Tenant) {
  const pct = seatPct(t)
  if (pct >= 90) return 'var(--danger)'
  if (pct >= 70) return 'var(--warning)'
  return 'var(--brand)'
}

function tenantStatusClass(status: Tenant['status']) {
  if (status === '正常') return 'success'
  if (status === '即将到期') return 'warning'
  return 'danger'
}

async function toggleTenant(id: string) {
  tenants.value = await api.toggleTenant(id)
  const target = tenants.value.find(t => t.id === id)
  Message.success(target?.status === '已停用' ? '租户已停用，席位与调用入口已冻结' : '租户已启用，可正常访问平台')
}

/* ============ 用量报表 ============ */
const usageTrendOption = computed<EChartsOption>(() => ({
  grid: { top: 20, left: 8, right: 12, bottom: 4, containLabel: true },
  tooltip: { trigger: 'axis' },
  xAxis: {
    type: 'category',
    data: metrics.dailyCalls.map(d => d.date),
    axisLine: { lineStyle: { color: '#e5e6eb' } },
    axisLabel: { color: '#86909c', fontSize: 11 }
  },
  yAxis: {
    type: 'value',
    splitLine: { lineStyle: { color: '#f2f3f5' } },
    axisLabel: { color: '#86909c', fontSize: 11 }
  },
  series: [{
    type: 'line',
    smooth: true,
    symbol: 'circle',
    symbolSize: 6,
    data: metrics.dailyCalls.map(d => d.value),
    itemStyle: { color: '#165dff' },
    lineStyle: { width: 2.5 },
    areaStyle: {
      color: {
        type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
        colorStops: [
          { offset: 0, color: 'rgba(22,93,255,.22)' },
          { offset: 1, color: 'rgba(22,93,255,0)' }
        ]
      }
    }
  }]
}))

const domainPieOption = computed<EChartsOption>(() => ({
  color: ['#165dff', '#00b42a', '#ff7d00', '#722ed1', '#13c2c2', '#f53f3f'],
  tooltip: { trigger: 'item' },
  legend: {
    bottom: 0, left: 'center', itemWidth: 10, itemHeight: 10,
    textStyle: { color: '#86909c', fontSize: 11 }
  },
  series: [{
    type: 'pie',
    radius: ['44%', '66%'],
    center: ['50%', '44%'],
    itemStyle: { borderColor: '#fff', borderWidth: 2 },
    label: { show: false },
    data: metrics.domainDistribution
  }]
}))

/* ============ SLA 看板 ============ */
interface SlaItem {
  name: string
  target: string
  current: string
  status: '达标' | '预警'
  note: string
}

const slaItems: SlaItem[] = [
  { name: '平台可用性', target: '≥ 99.9%', current: '99.95%', status: '达标', note: '按自然月统计，排除计划内维护窗口' },
  { name: 'P95 响应时延', target: '≤ 1.5s', current: '1.2s', status: '达标', note: '运行引擎网关 + 模型推理全链路' },
  { name: '工作流成功率', target: '≥ 98%', current: '98.6%', status: '达标', note: '失败自动重试 1 次后计入统计' },
  { name: '高风险人工确认率', target: '100%', current: '100%', status: '达标', note: '含用印 / 派单 / 发布 / 资金 / 合规初筛' },
  { name: '工单首响时长', target: '≤ 30min', current: '42min', status: '预警', note: '工作日 9:00-18:00 统计，需运营跟进' }
]

/* ============ 公告管理 ============ */
const announcements = ref<Announcement[]>([])
const announcementVisible = ref(false)
const announcementForm = reactive({
  title: '',
  type: '平台公告' as Announcement['type'],
  content: ''
})

function announcementTypeClass(type: Announcement['type']) {
  if (type === '版本更新') return 'primary'
  if (type === '培训通知') return 'success'
  return ''
}

function openAnnouncementModal() {
  announcementForm.title = ''
  announcementForm.type = '平台公告'
  announcementForm.content = ''
  announcementVisible.value = true
}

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

/* ============ 培训管理 ============ */
const TRAININGS = [
  {
    title: '工作流编排实战',
    desc: '从触发器到输出节点，掌握画布编排、变量映射、条件分支与 DSL 导入导出。',
    duration: '90 分钟',
    form: '直播 + 回放',
    audience: '业务骨干 / 开发者',
    icon: IconBranch,
    bg: '#e8f3ff',
    color: '#165dff'
  },
  {
    title: 'HITL 规范',
    desc: '高风险动作识别与人工确认节点设计，确保用印、派单、发布、资金场景可管可溯。',
    duration: '45 分钟',
    form: '文档 + 案例',
    audience: '业务负责人 / 合规',
    icon: IconSafe,
    bg: '#ffece8',
    color: '#f53f3f'
  },
  {
    title: '知识库运营',
    desc: '文档清洗、切片策略、混合检索调优与引用溯源，提升问答命中率与可信度。',
    duration: '60 分钟',
    form: '录播',
    audience: '知识管理员',
    icon: IconBook,
    bg: '#e8ffea',
    color: '#00b42a'
  }
]

function viewTraining(title: string) {
  Message.success(`已打开「${title}」培训材料（一期占位，二期接入课程中心）`)
}

onMounted(async () => {
  announcements.value = await api.listAnnouncements()
  tenants.value = await api.listTenants()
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
