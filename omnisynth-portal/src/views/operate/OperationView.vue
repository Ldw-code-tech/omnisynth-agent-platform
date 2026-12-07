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
      <!-- 用量报表 -->
      <a-tab-pane key="usage" title="用量报表">
        <!-- 用量指标：本月调用、成功率、活跃用户与平均时延，环比文案由运营口径维护 -->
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

        <!-- 图表区：左侧近 7 日调用趋势，右侧业务域调用占比，统一由 BaseChart 渲染 -->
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
        <!-- SLA 指标：可用性、P95 时延、工作流成功率与高风险人工确认率 -->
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
            <!-- 公告列表：按发布时间倒序展示标题、类型、内容与发布人，空态引导发布第一条 -->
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
        <!-- 培训卡片：覆盖工作流编排、HITL 规范与知识库运营，展示时长、形式与适用人群 -->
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
import type { EChartsOption } from 'echarts'
import {
  IconBook, IconBranch, IconCheckCircle, IconInfoCircle, IconNotification,
  IconPlayArrow, IconPlus, IconSafe, IconSchedule, IconThunderbolt, IconUser, IconUserGroup
} from '@arco-design/web-vue/es/icon'
import BaseChart from '@/components/BaseChart.vue'
import { api } from '@/api'
import type { Announcement } from '@/types'

// 默认打开用量报表，运营首屏最关注调用规模与成功率
const activeTab = ref('usage')
// 平台指标快照：api.metrics() 返回种子数据的深拷贝，一期不需要响应式刷新
const metrics = api.metrics()

/* ============ 用量报表 ============ */
/** 近 7 日调用趋势：平滑折线 + 渐变面积，强调调用量的整体走势 */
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
    // 面积渐变从品牌蓝到透明，避免大面积色块遮挡网格线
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

/** 业务域调用占比：环形饼图隐藏扇区标签，靠底部图例识别业务域，更适合窄栏布局 */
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
// SLA 指标定义：目标值用于对照，当前值一期为运营人工填报，status 决定表格告警色
interface SlaItem {
  name: string
  target: string
  current: string
  status: '达标' | '预警'
  note: string
}

// 一期 SLA 半静态数据：工单首响时长未达标，作为唯一的预警项驱动运营跟进
const slaItems: SlaItem[] = [
  { name: '平台可用性', target: '≥ 99.9%', current: '99.95%', status: '达标', note: '按自然月统计，排除计划内维护窗口' },
  { name: 'P95 响应时延', target: '≤ 1.5s', current: '1.2s', status: '达标', note: '运行引擎网关 + 模型推理全链路' },
  { name: '工作流成功率', target: '≥ 98%', current: '98.6%', status: '达标', note: '失败自动重试 1 次后计入统计' },
  { name: '高风险人工确认率', target: '100%', current: '100%', status: '达标', note: '含用印 / 派单 / 发布 / 资金 / 合规初筛' },
  { name: '工单首响时长', target: '≤ 30min', current: '42min', status: '预警', note: '工作日 9:00-18:00 统计，需运营跟进' }
]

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

/* ============ 培训管理 ============ */
// 一期培训材料清单：仅用于展示课程主题、时长、形式与适用人群，点击不跳转真实课程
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

/** 查看培训：一期只提示占位，二期接入课程中心后再跳转真实课时与回放 */
function viewTraining(title: string) {
  Message.success(`已打开「${title}」培训材料（一期占位，二期接入课程中心）`)
}

// 首次进入拉取公告列表；用量指标为同步快照，无需额外请求
onMounted(async () => {
  announcements.value = await api.listAnnouncements()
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
