<!--
  模型调优闭环（M13）
  ==================================================================
  用户场景：运营把线上「点赞 / 采纳 / 纠错」回流成训练样本，分给标注同学修正，
            再提交 SFT 微调任务，最后沿「回流 → 评测集 → 版本 → 灰度」追踪闭环。
  数据来源：/api/v1/tuning/*（os_tuning_sample / os_tuning_annotation / os_tuning_finetune_job），
            不新建并行页面数据源，样本全部由既有会话消息与执行记录回流而来。
  关键取舍：训练平台未配置时任务为「已降级」并给出提示词优化建议——本页照实展示，
            不绘制伪造的训练曲线；评测集（M9）与灰度（M15）未上线时闭环步骤显示「未就绪」。
-->
<template>
  <div class="tuning">
    <div class="page-head">
      <div>
        <h1>模型调优闭环</h1>
        <p class="muted small">
          把线上使用中的点赞、采纳与纠错回流成训练样本，经标注质检后进入 SFT 微调；
          每一步都能追到原始会话或任务执行，规则是「不回流就没有语料，不质检就不进训练集」。
        </p>
      </div>
      <div class="acts">
        <a-button :loading="collecting" @click="collectAll">
          <template #icon><icon-refresh /></template>
          采集回流
        </a-button>
        <a-button @click="reload">
          <template #icon><icon-sync /></template>
          刷新
        </a-button>
      </div>
    </div>

    <!-- 回流概览：只展示后端统计，不做前端累计 -->
    <div class="stats">
      <div v-for="card in statCards" :key="card.label" class="stat-card">
        <div class="stat-value">{{ card.value }}</div>
        <div class="stat-label">{{ card.label }}</div>
        <div class="stat-hint small muted">{{ card.hint }}</div>
      </div>
    </div>

    <a-tabs v-model:active-key="activeTab" type="line">
      <!-- ============ 回流样本 ============ -->
      <a-tab-pane key="samples" title="回流样本">
        <div class="filters">
          <a-radio-group v-model="sampleSignal" type="button" size="small" @change="loadSamples">
            <a-radio value="">全部信号</a-radio>
            <a-radio value="点赞">点赞</a-radio>
            <a-radio value="采纳">采纳</a-radio>
            <a-radio value="纠错">纠错</a-radio>
          </a-radio-group>
          <a-select
            v-model="sampleStatus"
            size="small"
            style="width: 140px"
            allow-clear
            placeholder="全部状态"
            @change="loadSamples"
          >
            <a-option value="待标注">待标注</a-option>
            <a-option value="标注中">标注中</a-option>
            <a-option value="已入库">已入库</a-option>
            <a-option value="已废弃">已废弃</a-option>
          </a-select>
          <span class="small muted">共 {{ samples.length }} 条样本</span>
        </div>

        <a-empty v-if="!sampleLoading && !samples.length" description="还没有回流样本，点击右上角「采集回流」" />
        <div v-else class="sample-list">
          <div v-for="sample in samples" :key="sample.id" class="panel sample">
            <div class="sample-head">
              <a-space size="mini">
                <a-tag :color="signalColor(sample.feedbackType)" size="small">{{ sample.feedbackType }}</a-tag>
                <a-tag size="small" :color="sampleStatusColor(sample.status)">{{ sample.status }}</a-tag>
                <span class="small muted">质量分 {{ sample.qualityScore }}</span>
                <span class="small muted">{{ sample.scene || '未标注场景' }}</span>
              </a-space>
              <span class="small muted">{{ sample.createdAt }}</span>
            </div>
            <div class="io-row">
              <label>输入</label>
              <pre>{{ sample.inputText || '—' }}</pre>
            </div>
            <div class="io-row">
              <label>原始输出</label>
              <pre>{{ sample.outputText || '—' }}</pre>
            </div>
            <div v-if="sample.expectText" class="io-row">
              <label>期望输出</label>
              <pre class="expect">{{ sample.expectText }}</pre>
            </div>
            <div class="sample-foot">
              <span class="small muted mono">
                来源 {{ sample.sourceType }} / {{ sample.sourceId }}
                <template v-if="sample.sourceFeedbackId"> · 评价 {{ sample.sourceFeedbackId }}</template>
              </span>
              <a-space size="mini">
                <a-button
                  v-if="sample.status !== '已废弃' && sample.status !== '已入库'"
                  type="text"
                  size="mini"
                  @click="openAssign(sample)"
                >分配标注</a-button>
                <a-popconfirm
                  v-if="sample.status !== '已废弃' && sample.status !== '已入库'"
                  content="废弃后该样本不再进入训练集，确定？"
                  @ok="discard(sample)"
                >
                  <a-button type="text" size="mini" status="danger">废弃</a-button>
                </a-popconfirm>
              </a-space>
            </div>
          </div>
        </div>
      </a-tab-pane>

      <!-- ============ 标注与质检 ============ -->
      <a-tab-pane key="annotations" title="标注与质检">
        <div class="filters">
          <a-radio-group v-model="annotationScope" type="button" size="small" @change="loadAnnotations">
            <a-radio value="all">全部任务</a-radio>
            <a-radio value="mine">分配给我的</a-radio>
          </a-radio-group>
          <a-select
            v-model="annotationStatus"
            size="small"
            style="width: 140px"
            allow-clear
            placeholder="全部状态"
            @change="loadAnnotations"
          >
            <a-option value="待分配">待分配</a-option>
            <a-option value="标注中">标注中</a-option>
            <a-option value="待质检">待质检</a-option>
            <a-option value="已完成">已完成</a-option>
          </a-select>
          <span class="small muted">共 {{ annotations.length }} 条标注任务</span>
        </div>

        <a-empty v-if="!annotationLoading && !annotations.length" description="暂无标注任务，请先在样本页分配" />
        <a-table
          v-else
          :data="annotations"
          :pagination="false"
          row-key="id"
          size="small"
          :scroll="{ x: 1080 }"
        >
          <template #columns>
            <a-table-column title="样本输入" :width="260">
              <template #cell="{ record }">
                <span class="ellipsis" :title="record.sampleInput">{{ record.sampleInput || '—' }}</span>
              </template>
            </a-table-column>
            <a-table-column title="标注人" :width="120">
              <template #cell="{ record }">{{ record.assignee || '待分配' }}</template>
            </a-table-column>
            <a-table-column title="状态" :width="100">
              <template #cell="{ record }">
                <a-tag size="small" :color="annotationStatusColor(record.status)">{{ record.status }}</a-tag>
              </template>
            </a-table-column>
            <a-table-column title="标注结论" :width="90">
              <template #cell="{ record }">{{ record.judge || '—' }}</template>
            </a-table-column>
            <a-table-column title="驳回次数" :width="100">
              <template #cell="{ record }">
                <span :class="{ danger: record.rejectCount > 0 }">{{ record.rejectCount }}</span>
              </template>
            </a-table-column>
            <a-table-column title="截止时间" :width="150">
              <template #cell="{ record }">{{ record.deadline || '—' }}</template>
            </a-table-column>
            <a-table-column title="操作" :width="220">
              <template #cell="{ record }">
                <a-space size="mini">
                  <a-button
                    v-if="record.status === '标注中' || record.status === '待分配'"
                    type="text"
                    size="mini"
                    @click="openSubmit(record)"
                  >提交标注</a-button>
                  <a-button
                    v-if="record.status === '待质检'"
                    type="text"
                    size="mini"
                    @click="openReview(record)"
                  >质检</a-button>
                  <a-tooltip v-if="record.reviewComment" :content="record.reviewComment">
                    <span class="small muted">质检意见</span>
                  </a-tooltip>
                </a-space>
              </template>
            </a-table-column>
          </template>
        </a-table>
      </a-tab-pane>

      <!-- ============ 微调任务 ============ -->
      <a-tab-pane key="finetune" title="微调任务">
        <div class="filters">
          <a-space size="mini">
            <span class="small muted">预置 SFT 配方：</span>
            <a-tag
              v-for="preset in presets"
              :key="preset.id"
              checkable
              :color="preset.id === selectedPreset ? 'arcoblue' : 'gray'"
              @click="usePreset(preset)"
            >{{ preset.name }}</a-tag>
          </a-space>
        </div>

        <div class="panel create-panel">
          <div class="panel-h"><b>新建微调任务</b>
            <span class="small muted">训练平台未配置时会降级为提示词优化建议，不会产生假训练结果</span>
          </div>
          <a-form :model="jobForm" layout="vertical" auto-label-width>
            <a-row :gutter="16">
              <a-col :span="8">
                <a-form-item label="任务名称" required>
                  <a-input v-model="jobForm.name" placeholder="如：问答纠错 SFT" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="基座模型">
                  <a-input v-model="jobForm.baseModel" placeholder="默认使用预置 SFT 模型" />
                </a-form-item>
              </a-col>
              <a-col :span="8">
                <a-form-item label="语料范围">
                  <a-select v-model="jobForm.sampleScope">
                    <a-option value="已入库">全部已入库样本</a-option>
                    <a-option value="点赞">仅点赞</a-option>
                    <a-option value="采纳">仅采纳</a-option>
                    <a-option value="纠错">仅纠错</a-option>
                  </a-select>
                </a-form-item>
              </a-col>
            </a-row>
            <a-form-item label="训练超参（JSON，可留空）">
              <a-input v-model="jobForm.trainingParams" placeholder='{"learningRate":"1e-4","maxSteps":1500}' />
            </a-form-item>
            <a-form-item label="关联智能体 ID（可选，闭环灰度步骤据此判定）">
              <a-input v-model="jobForm.agentId" placeholder="如 agent-xx，可留空，之后在闭环抽屉里再应用" />
            </a-form-item>
            <a-space>
              <a-button type="primary" :loading="creating" @click="createJob">提交微调任务</a-button>
              <a-button @click="resetJobForm">重置</a-button>
            </a-space>
          </a-form>
        </div>

        <a-empty v-if="!jobLoading && !jobs.length" description="暂无微调任务" />
        <div v-else class="job-list">
          <div v-for="job in jobs" :key="job.id" class="panel job">
            <div class="job-head">
              <a-space size="mini">
                <b>{{ job.name }}</b>
                <a-tag size="small" :color="stageColor(job.stage)">{{ job.stage }}</a-tag>
                <span class="small muted">{{ job.baseModel }}</span>
                <span class="small muted">语料 {{ job.sampleCount }} 条 · {{ job.sampleScope }}</span>
              </a-space>
              <a-space size="mini">
                <a-button
                  v-if="job.stage === '已提交'"
                  type="text"
                  size="mini"
                  @click="advance(job, '训练中')"
                >标记训练中</a-button>
                <a-button
                  v-if="job.stage === '训练中'"
                  type="text"
                  size="mini"
                  @click="advance(job, '已完成')"
                >标记完成</a-button>
                <a-button
                  v-if="job.providerJobId"
                  type="text"
                  size="mini"
                  :loading="syncingJob === job.id"
                  @click="syncJob(job)"
                >同步进度</a-button>
                <a-button type="text" size="mini" @click="openLoop(job)">闭环追踪</a-button>
              </a-space>
            </div>
            <div v-if="job.failureReason" class="small muted">
              降级原因：{{ job.failureReason }}
              <template v-if="job.provider"> · 平台 {{ job.provider }}</template>
            </div>
            <pre v-if="job.suggestion" class="suggestion">{{ job.suggestion }}</pre>
          </div>
        </div>

        <!-- 闭环追踪抽屉：四步状态直读后端 -->
        <a-drawer v-model:visible="loopVisible" :width="560" title="调优闭环追踪" unmount-on-close>
          <a-empty v-if="!loop" description="加载中" />
          <template v-else>
            <div class="small muted" style="margin-bottom: 12px">
              链路 {{ loop.traceId }} · {{ loop.finished ? '闭环已完成' : '仍有步骤未打通' }}
            </div>
            <a-steps :current="loopCurrent" direction="vertical" size="small">
              <a-step
                v-for="step in loop.steps"
                :key="step.step"
                :title="step.name"
                :description="`${step.status}：${step.detail}`"
                :status="stepStatus(step.status)"
              />
            </a-steps>
            <a-divider />
            <a-space>
              <a-button :loading="syncingEval" @click="syncEval">回流样本同步为评测用例</a-button>
              <span class="small muted">幂等：重复点击不会重复建用例</span>
            </a-space>
            <a-divider />
            <a-form layout="vertical" auto-label-width>
              <a-form-item label="应用到的智能体 ID">
                <a-input v-model="applyAgentId" placeholder="如 a-1001，会把版本号迭代一次" />
              </a-form-item>
              <a-button type="primary" :disabled="!applyAgentId" @click="applyLoop">应用到智能体</a-button>
            </a-form>
          </template>
        </a-drawer>
      </a-tab-pane>
    </a-tabs>

    <!-- 分配标注 -->
    <a-modal v-model:visible="assignVisible" title="分配标注任务" @ok="submitAssign">
      <a-form :model="assignForm" layout="vertical">
        <a-form-item label="样本">
          <div class="small muted ellipsis">{{ assignSample?.inputText || '—' }}</div>
        </a-form-item>
        <a-form-item label="标注人" required>
          <a-input v-model="assignForm.assignee" placeholder="填写标注同学的用户名" />
        </a-form-item>
        <a-form-item label="截止日期">
          <a-date-picker v-model="assignDeadline" style="width: 100%" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 提交标注 -->
    <a-modal v-model:visible="submitVisible" title="提交标注结果" @ok="submitAnnotation">
      <a-form :model="submitForm" layout="vertical">
        <a-form-item label="样本原始输出">
          <div class="small muted">{{ currentAnnotation?.sampleOutput || '—' }}</div>
        </a-form-item>
        <a-form-item label="标注结论">
          <a-radio-group v-model="submitForm.judge" type="button" size="small">
            <a-radio value="好">好</a-radio>
            <a-radio value="修正">修正</a-radio>
            <a-radio value="差">差</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item label="修正后的标准答案">
          <a-textarea v-model="submitForm.resultText" :auto-size="{ minRows: 3, maxRows: 8 }" placeholder="质检通过后会作为该样本的期望输出进入训练集" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 质检 -->
    <a-modal v-model:visible="reviewVisible" title="质检" @ok="submitReview">
      <a-form :model="reviewForm" layout="vertical">
        <a-form-item label="标注答案">
          <div class="small muted">{{ currentAnnotation?.resultText || '—' }}</div>
        </a-form-item>
        <a-form-item label="质检结论">
          <a-radio-group v-model="reviewForm.approved" type="button" size="small">
            <a-radio :value="true">通过</a-radio>
            <a-radio :value="false">驳回</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item :label="reviewForm.approved ? '质检意见（可选）' : '驳回原因（必填）'">
          <a-textarea v-model="reviewForm.comment" :auto-size="{ minRows: 2, maxRows: 5 }" placeholder="驳回会退回到标注中，并通知标注人重标" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 模型调优闭环页（T-M13-01 / T-M13-02 / T-M13-03 / T-M13-04 / T-M13-05）。
 *
 * 约定：
 * 1. 页面只展示后端真实状态：未配置训练平台 = 「已降级」，评测/灰度未上线 = 「未就绪」；
 * 2. 样本必须「已入库」才计入微调语料，前端不自行放宽口径；
 * 3. 采集回流是幂等动作，重复点击不会重复入库（后端 dedupKey 唯一键兜底）。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconRefresh, IconSync } from '@arco-design/web-vue/es/icon'
import {
  tuning, type FinetuneJob, type LoopView, type SampleStats, type TuningAnnotation, type TuningSample
} from '@/api/tuning'

const activeTab = ref('samples')
const collecting = ref(false)

const stats = ref<SampleStats | null>(null)

const samples = ref<TuningSample[]>([])
const sampleLoading = ref(false)
const sampleSignal = ref('')
const sampleStatus = ref('')

const annotations = ref<TuningAnnotation[]>([])
const annotationLoading = ref(false)
const annotationScope = ref('all')
const annotationStatus = ref('')

const presets = ref<FinetuneJob[]>([])
const jobs = ref<FinetuneJob[]>([])
const jobLoading = ref(false)
const creating = ref(false)
const selectedPreset = ref('')

const loopVisible = ref(false)
const loop = ref<LoopView | null>(null)
const applyAgentId = ref('')
const syncingJob = ref('')
const syncingEval = ref(false)

const assignVisible = ref(false)
const assignSample = ref<TuningSample | null>(null)
const assignForm = reactive({ assignee: '' })
const assignDeadline = ref<string | undefined>(undefined)

const submitVisible = ref(false)
const currentAnnotation = ref<TuningAnnotation | null>(null)
const submitForm = reactive({ judge: '修正', resultText: '' })

const reviewVisible = ref(false)
const reviewForm = reactive({ approved: true, comment: '' })

const jobForm = reactive({
  name: '',
  baseModel: '',
  sampleScope: '已入库',
  trainingParams: '',
  agentId: ''
})

const statCards = computed(() => [
  { label: '样本总量', value: stats.value?.total ?? 0, hint: '已回流的历史信号' },
  { label: '点赞 / 采纳', value: `${stats.value?.likes ?? 0} / ${stats.value?.adopted ?? 0}`, hint: '正向语料' },
  { label: '纠错', value: stats.value?.corrections ?? 0, hint: '需人工修正' },
  { label: '已入库', value: stats.value?.ready ?? 0, hint: `入集率 ${stats.value?.readyRate ?? 0}%` },
  { label: '待标注', value: stats.value?.pendingAnnotation ?? 0, hint: '尚未分派' }
])

const loopCurrent = computed(() => {
  const steps = loop.value?.steps ?? []
  const index = steps.findIndex(step => step.status !== '已完成' && step.status !== '降级通过')
  return index < 0 ? steps.length : index
})

onMounted(async () => {
  await Promise.all([loadStats(), loadSamples(), loadAnnotations(), loadJobs(), loadPresets()])
})

async function loadStats() {
  try {
    stats.value = await tuning.sampleStats()
  } catch (error) {
    Message.error((error as Error).message)
  }
}

async function loadSamples() {
  sampleLoading.value = true
  try {
    samples.value = await tuning.samples({
      status: sampleStatus.value || undefined,
      feedbackType: sampleSignal.value || undefined
    })
  } catch (error) {
    Message.error((error as Error).message)
    samples.value = []
  } finally {
    sampleLoading.value = false
  }
}

async function loadAnnotations() {
  annotationLoading.value = true
  try {
    annotations.value = await tuning.annotations({
      scope: annotationScope.value,
      status: annotationStatus.value || undefined
    })
  } catch (error) {
    Message.error((error as Error).message)
    annotations.value = []
  } finally {
    annotationLoading.value = false
  }
}

async function loadJobs() {
  jobLoading.value = true
  try {
    jobs.value = await tuning.jobs()
  } catch (error) {
    Message.error((error as Error).message)
    jobs.value = []
  } finally {
    jobLoading.value = false
  }
}

async function loadPresets() {
  try {
    presets.value = await tuning.presets()
  } catch {
    // 预置配方是便捷入口，失败不影响主流程
    presets.value = []
  }
}

/** 采集回流：幂等动作，返回新增条数 */
async function collectAll() {
  collecting.value = true
  try {
    const created = await tuning.collect()
    Message.success(created > 0 ? `本次新增 ${created} 条回流样本` : '没有新的可回流信号')
    await Promise.all([loadStats(), loadSamples()])
  } catch (error) {
    Message.error((error as Error).message)
  } finally {
    collecting.value = false
  }
}

function reload() {
  loadStats()
  loadSamples()
  loadAnnotations()
  loadJobs()
}

async function discard(sample: TuningSample) {
  try {
    await tuning.discardSample(sample.id, '运营判定为不可学习样本')
    Message.success('已废弃')
    await Promise.all([loadStats(), loadSamples()])
  } catch (error) {
    Message.error((error as Error).message)
  }
}

function openAssign(sample: TuningSample) {
  assignSample.value = sample
  assignForm.assignee = ''
  assignDeadline.value = undefined
  assignVisible.value = true
}

async function submitAssign() {
  if (!assignSample.value) return
  if (!assignForm.assignee.trim()) {
    Message.warning('请填写标注人')
    return
  }
  try {
    await tuning.assign({
      sampleId: assignSample.value.id,
      assignee: assignForm.assignee.trim(),
      deadline: (assignDeadline.value as string) || undefined
    })
    Message.success('已分配，标注人将收到待办通知')
    assignVisible.value = false
    await Promise.all([loadSamples(), loadAnnotations()])
  } catch (error) {
    Message.error((error as Error).message)
  }
}

function openSubmit(record: TuningAnnotation) {
  currentAnnotation.value = record
  submitForm.judge = record.judge || '修正'
  submitForm.resultText = record.resultText || record.sampleExpect || ''
  submitVisible.value = true
}

async function submitAnnotation() {
  if (!currentAnnotation.value) return
  try {
    await tuning.submitAnnotation({
      annotationId: currentAnnotation.value.id,
      resultText: submitForm.resultText,
      judge: submitForm.judge
    })
    Message.success('已提交，等待质检')
    submitVisible.value = false
    await loadAnnotations()
  } catch (error) {
    Message.error((error as Error).message)
  }
}

function openReview(record: TuningAnnotation) {
  currentAnnotation.value = record
  reviewForm.approved = true
  reviewForm.comment = ''
  reviewVisible.value = true
}

async function submitReview() {
  if (!currentAnnotation.value) return
  if (!reviewForm.approved && !reviewForm.comment.trim()) {
    Message.warning('驳回必须填写原因')
    return
  }
  try {
    await tuning.reviewAnnotation({
      annotationId: currentAnnotation.value.id,
      approved: reviewForm.approved,
      comment: reviewForm.comment.trim() || undefined
    })
    Message.success(reviewForm.approved ? '质检通过，样本已入库' : '已驳回，退回标注人重标')
    reviewVisible.value = false
    await Promise.all([loadAnnotations(), loadStats(), loadSamples()])
  } catch (error) {
    Message.error((error as Error).message)
  }
}

function usePreset(preset: FinetuneJob) {
  selectedPreset.value = preset.id
  jobForm.name = preset.name
  jobForm.baseModel = preset.baseModel || ''
  jobForm.sampleScope = preset.sampleScope || '已入库'
  jobForm.trainingParams = preset.trainingParams || ''
}

function resetJobForm() {
  selectedPreset.value = ''
  jobForm.name = ''
  jobForm.baseModel = ''
  jobForm.sampleScope = '已入库'
  jobForm.trainingParams = ''
  jobForm.agentId = ''
}

async function createJob() {
  if (!jobForm.name.trim()) {
    Message.warning('请填写任务名称')
    return
  }
  creating.value = true
  try {
    const job = await tuning.createJob({
      name: jobForm.name.trim(),
      baseModel: jobForm.baseModel.trim() || undefined,
      sampleScope: jobForm.sampleScope,
      trainingParams: jobForm.trainingParams.trim() || undefined,
      agentId: jobForm.agentId.trim() || undefined
    })
    if (job.stage === '已降级') {
      Message.warning(`已降级：${job.failureReason}，已生成提示词优化建议`)
    } else {
      Message.success('已提交训练平台')
    }
    await loadJobs()
  } catch (error) {
    Message.error((error as Error).message)
  } finally {
    creating.value = false
  }
}

async function advance(job: FinetuneJob, stage: string) {
  try {
    await tuning.advanceJob(job.id, stage)
    Message.success(`已更新为「${stage}」`)
    await loadJobs()
  } catch (error) {
    Message.error((error as Error).message)
  }
}

async function openLoop(job: FinetuneJob) {
  applyAgentId.value = ''
  loop.value = null
  loopVisible.value = true
  try {
    loop.value = await tuning.loop(job.id)
  } catch (error) {
    Message.error((error as Error).message)
  }
}

async function syncJob(job: FinetuneJob) {
  syncingJob.value = job.id
  try {
    const updated = await tuning.syncJob(job.id)
    Message.success(`已同步，当前阶段：${updated.stage}`)
    await loadJobs()
  } catch (error) {
    Message.error((error as Error).message)
  } finally {
    syncingJob.value = ''
  }
}

async function syncEval() {
  if (!loop.value) return
  syncingEval.value = true
  try {
    const result = await tuning.syncEvalCases(loop.value.jobId)
    if (result.created > 0) {
      Message.success(`已同步 ${result.created} 条评测用例`)
    } else {
      Message.info('没有新增用例（此前已同步或暂无已入库样本）')
    }
    loop.value = await tuning.loop(loop.value.jobId)
  } catch (error) {
    Message.error((error as Error).message)
  } finally {
    syncingEval.value = false
  }
}

async function applyLoop() {
  if (!loop.value || !applyAgentId.value.trim()) return
  try {
    const step = await tuning.applyLoop(loop.value.jobId, applyAgentId.value.trim())
    Message.success(step.detail)
    loop.value = await tuning.loop(loop.value.jobId)
  } catch (error) {
    Message.error((error as Error).message)
  }
}

function signalColor(signal: string): string {
  if (signal === '点赞') return 'green'
  if (signal === '采纳') return 'arcoblue'
  return 'orange'
}

function sampleStatusColor(status: string): string {
  if (status === '已入库') return 'green'
  if (status === '已废弃') return 'gray'
  if (status === '标注中') return 'arcoblue'
  return 'orange'
}

function annotationStatusColor(status: string): string {
  if (status === '已完成') return 'green'
  if (status === '待质检') return 'arcoblue'
  if (status === '标注中') return 'orange'
  return 'gray'
}

function stageColor(stage: string): string {
  if (stage === '已完成') return 'green'
  if (stage === '已降级') return 'orange'
  if (stage === '失败') return 'red'
  if (stage === '已提交' || stage === '训练中') return 'arcoblue'
  return 'gray'
}

function stepStatus(status: string): 'finish' | 'process' | 'wait' | 'error' {
  if (status === '已完成' || status === '降级通过') return 'finish'
  if (status === '进行中') return 'process'
  if (status === '未就绪') return 'wait'
  return 'error'
}
</script>

<style scoped>
.tuning { padding: 4px 0 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 12px; }
.page-head h1 { font-size: 20px; margin: 0 0 6px; }
.page-head p { margin: 0; max-width: 820px; line-height: 1.6; }
.acts { display: flex; gap: 8px; }
.stats { display: grid; grid-template-columns: repeat(5, 1fr); gap: 12px; margin-bottom: 16px; }
.stat-card { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 12px 14px; }
.stat-value { font-size: 22px; font-weight: 600; line-height: 1.3; }
.stat-label { font-size: 13px; color: var(--color-text-2); }
.stat-hint { margin-top: 2px; }
.filters { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; flex-wrap: wrap; }
.panel { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.panel-h { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.sample-list, .job-list { display: flex; flex-direction: column; gap: 10px; }
.sample-head, .job-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.sample-foot { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-top: 8px; }
.io-row { display: grid; grid-template-columns: 72px 1fr; gap: 8px; align-items: start; margin-top: 6px; }
.io-row label { color: var(--color-text-3); font-size: 12px; line-height: 22px; }
.io-row pre { margin: 0; padding: 8px 10px; background: var(--color-fill-1); border-radius: 6px; max-height: 160px; overflow: auto; white-space: pre-wrap; word-break: break-all; font-size: 12px; }
.io-row pre.expect { background: rgb(var(--green-1)); }
.create-panel { margin-bottom: 12px; }
.suggestion { margin: 8px 0 0; padding: 10px 12px; background: var(--color-fill-1); border-radius: 6px; white-space: pre-wrap; font-size: 12px; line-height: 1.7; }
.ellipsis { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; display: inline-block; max-width: 100%; }
.small { font-size: 12px; }
.muted { color: var(--color-text-3); }
.mono { font-family: var(--font-mono, ui-monospace, SFMono-Regular, Menlo, monospace); }
.danger { color: rgb(var(--red-6)); }
</style>
