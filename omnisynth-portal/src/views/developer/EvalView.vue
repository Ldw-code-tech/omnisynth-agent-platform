<!--
  评测运营体系（M9）
  ==================================================================
  用户场景：开发者要给智能体上「发布前必须回归」这道闸门——
            先把 MCP Builder 评估集导入成评测用例（不重复造录题入口），
            补全期望输出与评分标准，跑一次回归，看准确率/成功率/耗时/成本，
            通过门禁后才允许进入灰度；要换版本时做 A/B 对比看差异是否显著。
  数据来源：/api/v1/eval/*（os_eval_case / os_eval_result），结果按 agentId+version 对账。
  关键取舍：模型不可用时后端降级为规则评分并置 degraded，本页如实提示「含降级」，
            不把规则结果说成 LLM 评分；无用例时不伪造通过率，直接标注「未覆盖」。
-->
<template>
  <div class="eval">
    <div class="page-head">
      <div>
        <h1>评测运营</h1>
        <p class="muted small">
          用例来自 MCP Builder 评估集或手工录入，支持「精确 / 包含 / 正则 / LLM」四档评分标准；
          回归通过率低于阈值时，智能体无法从灰度转正式上线。所有数字都来自真实模型调用，不做估算。
        </p>
      </div>
      <div class="acts">
        <a-select
          v-model="agentId"
          style="width: 240px"
          placeholder="选择智能体"
          allow-search
          @change="onAgentChange"
        >
          <a-option v-for="item in agents" :key="item.id" :value="item.id">
            {{ item.name }}（{{ item.version }} · {{ item.status }}）
          </a-option>
        </a-select>
        <a-button :loading="loading" @click="reload">
          <template #icon><icon-sync /></template>
          刷新
        </a-button>
      </div>
    </div>

    <a-empty v-if="!agents.length && !loading" description="还没有智能体，请先在智能体工作台创建" />

    <template v-else>
      <div class="stats">
        <div v-for="card in statCards" :key="card.label" class="stat-card">
          <div class="stat-value" :class="card.tone">{{ card.value }}</div>
          <div class="stat-label">{{ card.label }}</div>
          <div class="stat-hint small muted">{{ card.hint }}</div>
        </div>
      </div>

      <a-tabs v-model:active-key="activeTab" type="line">
        <!-- ============ 用例库 ============ -->
        <a-tab-pane key="cases" title="评测用例">
          <div class="filters">
            <a-input
              v-model="caseKeyword"
              size="small"
              style="width: 220px"
              placeholder="搜索用例名称或输入"
              allow-clear
              @press-enter="loadCases"
            />
            <a-select v-model="caseStatus" size="small" style="width: 120px" allow-clear placeholder="全部状态" @change="loadCases">
              <a-option value="启用">启用</a-option>
              <a-option value="停用">停用</a-option>
            </a-select>
            <a-button size="small" @click="loadCases">查询</a-button>
            <div class="grow" />
            <a-button size="small" @click="openImportMcp">
              <template #icon><icon-import /></template>
              从 MCP 评估集导入
            </a-button>
            <a-button size="small" @click="openImportJson">导入 JSON</a-button>
            <a-button size="small" @click="doExport">导出</a-button>
            <a-button size="small" type="primary" @click="openCaseForm()">新建用例</a-button>
          </div>

          <a-table
            v-if="cases.length"
            :data="cases"
            :pagination="{ pageSize: 10, showTotal: true }"
            row-key="id"
            size="small"
            :bordered="false"
          >
            <template #columns>
              <a-table-column title="用例" data-index="name" :width="220">
                <template #cell="{ record }">
                  <div class="case-name">{{ record.name }}</div>
                  <div class="small muted">
                    {{ record.agentName || '通用用例' }} · {{ record.category || '未分类' }}
                  </div>
                </template>
              </a-table-column>
              <a-table-column title="输入" data-index="inputText">
                <template #cell="{ record }">
                  <span class="ellipsis" :title="record.inputText">{{ record.inputText }}</span>
                </template>
              </a-table-column>
              <a-table-column title="期望输出" data-index="expectText" :width="200">
                <template #cell="{ record }">
                  <span v-if="record.expectText" class="ellipsis" :title="record.expectText">
                    {{ record.expectText }}
                  </span>
                  <a-tag v-else size="small" color="orange">待补充</a-tag>
                </template>
              </a-table-column>
              <a-table-column title="评分标准" data-index="scoring" :width="110">
                <template #cell="{ record }">
                  <a-tag size="small" :color="scoringColor(record.scoring)">{{ record.scoring }}</a-tag>
                </template>
              </a-table-column>
              <a-table-column title="来源" data-index="sourceType" :width="100">
                <template #cell="{ record }">
                  <span class="small muted">{{ record.sourceType === 'mcp' ? 'MCP 评估集' : '手工' }}</span>
                </template>
              </a-table-column>
              <a-table-column title="状态" data-index="status" :width="80">
                <template #cell="{ record }">
                  <a-tag size="small" :color="record.status === '启用' ? 'green' : 'gray'">{{ record.status }}</a-tag>
                </template>
              </a-table-column>
              <a-table-column title="操作" :width="150">
                <template #cell="{ record }">
                  <a-space size="mini">
                    <a-button type="text" size="mini" @click="openCaseDetail(record)">详情</a-button>
                    <a-button type="text" size="mini" @click="openCaseForm(record)">编辑</a-button>
                    <a-popconfirm content="删除后历史评测结果仍保留用于追溯，确定删除？" @ok="removeCase(record)">
                      <a-button type="text" size="mini" status="danger">删除</a-button>
                    </a-popconfirm>
                  </a-space>
                </template>
              </a-table-column>
            </template>
          </a-table>
          <a-empty v-else description="还没有用例，建议先「从 MCP 评估集导入」或新建" />
        </a-tab-pane>

        <!-- ============ 执行与结果 ============ -->
        <a-tab-pane key="runs" title="评测执行">
          <div class="panel run-panel">
            <a-space wrap>
              <span class="small">评分器</span>
              <a-radio-group v-model="scorer" type="button" size="small">
                <a-radio value="自动">自动（有模型走 LLM）</a-radio>
                <a-radio value="规则">仅规则</a-radio>
              </a-radio-group>
              <a-input v-model="judgeModel" size="small" style="width: 200px" placeholder="评委模型（留空用默认）" />
              <a-button type="primary" size="small" :loading="running" :disabled="!agentId" @click="runEval">
                <template #icon><icon-play-circle /></template>
                执行回归评测
              </a-button>
              <span class="small muted">本次覆盖 {{ enabledCaseCount }} 条启用用例</span>
            </a-space>
            <div v-if="runSummary" class="run-summary">
              <a-space wrap>
                <a-tag color="arcoblue">批次 {{ runSummary.runId }}</a-tag>
                <a-tag :color="runSummary.passRate >= 80 ? 'green' : 'red'">
                  通过率 {{ runSummary.passRate }}%（{{ runSummary.passed }}/{{ runSummary.total }}）
                </a-tag>
                <a-tag>评分器 {{ runSummary.scorer }}</a-tag>
                <a-tag v-if="runSummary.degraded" color="orange">含降级（模型不可用已退回规则）</a-tag>
                <span class="small muted">平均耗时 {{ runSummary.avgLatencyMs }}ms · Token {{ runSummary.totalTokens }} · 成本 {{ runSummary.totalCost }}</span>
              </a-space>
            </div>
          </div>

          <a-table
            v-if="lastResults.length"
            :data="lastResults"
            row-key="id"
            size="small"
            :pagination="{ pageSize: 10, showTotal: true }"
          >
            <template #columns>
              <a-table-column title="用例" data-index="caseName" :width="200">
                <template #cell="{ record }">
                  <span class="ellipsis" :title="record.caseName">{{ record.caseName }}</span>
                </template>
              </a-table-column>
              <a-table-column title="判定" data-index="passed" :width="80">
                <template #cell="{ record }">
                  <a-tag size="small" :color="record.passed ? 'green' : 'red'">
                    {{ record.passed ? '通过' : '未通过' }}
                  </a-tag>
                </template>
              </a-table-column>
              <a-table-column title="得分" data-index="score" :width="70" />
              <a-table-column title="实际输出" data-index="actualText">
                <template #cell="{ record }">
                  <span class="ellipsis" :title="record.actualText || record.failReason || ''">
                    {{ record.actualText || record.failReason || '—' }}
                  </span>
                </template>
              </a-table-column>
              <a-table-column title="评分器" data-index="scorer" :width="110">
                <template #cell="{ record }">
                  <a-tag size="small" :color="record.degraded ? 'orange' : 'arcoblue'">
                    {{ record.scorer }}{{ record.degraded ? '（降级）' : '' }}
                  </a-tag>
                </template>
              </a-table-column>
              <a-table-column title="耗时" data-index="latencyMs" :width="90">
                <template #cell="{ record }">{{ record.latencyMs }}ms</template>
              </a-table-column>
              <a-table-column title="原因" data-index="reason" :width="200">
                <template #cell="{ record }">
                  <span class="ellipsis" :title="record.reason || ''">{{ record.reason }}</span>
                </template>
              </a-table-column>
            </template>
          </a-table>
          <a-empty v-else description="还没有执行结果，选好智能体后点「执行回归评测」" />
        </a-tab-pane>

        <!-- ============ 指标看板 ============ -->
        <a-tab-pane key="metrics" title="指标看板">
          <div class="filters">
            <a-radio-group v-model="metricDays" type="button" size="small" @change="loadMetrics">
              <a-radio :value="7">近 7 天</a-radio>
              <a-radio :value="30">近 30 天</a-radio>
              <a-radio :value="0">全部</a-radio>
            </a-radio-group>
            <span class="small muted">准确率 = 通过用例 / 总用例；采纳率 = 达到门禁阈值的运行占比</span>
          </div>

          <div v-if="metrics" class="metric-grid">
            <div class="panel">
              <div class="panel-h"><strong>按版本</strong><span class="small muted">共 {{ metrics.runCount }} 次运行</span></div>
              <a-table :data="metrics.versions" row-key="version" size="small" :pagination="false">
                <template #columns>
                  <a-table-column title="版本" data-index="version" :width="100" />
                  <a-table-column title="用例数" data-index="total" :width="80" />
                  <a-table-column title="通过" data-index="passed" :width="70" />
                  <a-table-column title="准确率" :width="140">
                    <template #cell="{ record }">
                      <a-progress :percent="record.accuracy / 100" size="small" :show-text="false" />
                      <span class="small">{{ record.accuracy }}%</span>
                    </template>
                  </a-table-column>
                  <a-table-column title="平均耗时" data-index="avgLatencyMs" :width="100">
                    <template #cell="{ record }">{{ record.avgLatencyMs }}ms</template>
                  </a-table-column>
                  <a-table-column title="成本" data-index="totalCost" :width="90" />
                  <a-table-column title="最近运行" data-index="lastRunAt" />
                </template>
              </a-table>
            </div>
            <div class="panel">
              <div class="panel-h"><strong>按天趋势</strong><span class="small muted">准确率</span></div>
              <a-empty v-if="!metrics.trend.length" description="所选区间没有评测记录" />
              <div v-else class="trend">
                <div v-for="point in metrics.trend" :key="point.date" class="trend-row">
                  <span class="small mono">{{ point.date }}</span>
                  <div class="trend-bar">
                    <div class="trend-fill" :style="{ width: point.accuracy + '%' }" />
                  </div>
                  <span class="small">{{ point.accuracy }}%（{{ point.passed }}/{{ point.total }}）</span>
                </div>
              </div>
            </div>
          </div>
          <a-empty v-else description="选择智能体后查看指标" />
        </a-tab-pane>

        <!-- ============ 回归门禁 ============ -->
        <a-tab-pane key="gate" title="回归门禁">
          <div class="filters">
            <a-button size="small" :disabled="!agentId" @click="loadGate">检查当前版本门禁</a-button>
            <span class="small muted">门禁挂在「灰度中 → 已上线」之前，不通过会直接拦截并写入审计</span>
          </div>
          <div v-if="gate" class="panel gate" :class="gate.passed ? 'ok' : 'block'">
            <div class="gate-head">
              <a-tag :color="gate.passed ? 'green' : 'red'" size="medium">
                {{ gate.passed ? '允许进入灰度' : '禁止进入灰度' }}
              </a-tag>
              <span class="small muted">{{ gate.agentName }} · {{ gate.agentVersion }}</span>
            </div>
            <p class="gate-msg">{{ gate.message }}</p>
            <div class="gate-nums small">
              <span>通过率 {{ gate.passRate }}%</span>
              <span>阈值 {{ gate.threshold }}%</span>
              <span>启用用例 {{ gate.caseCount }}</span>
              <span>本次判定 {{ gate.total }} 条，失败 {{ gate.failed }} 条</span>
            </div>
            <div v-if="gate.failedCases.length" class="failed-list">
              <div class="small muted">未通过用例：</div>
              <a-space wrap>
                <a-tag v-for="name in gate.failedCases" :key="name" size="small" color="red">{{ name }}</a-tag>
              </a-space>
            </div>
          </div>
          <a-empty v-else description="选择智能体后点「检查当前版本门禁」" />
        </a-tab-pane>

        <!-- ============ A/B 对比 ============ -->
        <a-tab-pane key="ab" title="A/B 对比">
          <div class="panel">
            <a-space wrap>
              <a-input v-model="abLeft" size="small" style="width: 140px" placeholder="左版本，如 v1.2" />
              <a-input v-model="abRight" size="small" style="width: 140px" placeholder="右版本，如 v1.3" />
              <a-button type="primary" size="small" :loading="abLoading" :disabled="!agentId" @click="runAb">
                并行评测并对比
              </a-button>
              <span class="small muted">两版本各跑一次全部启用用例，按 caseId 对齐后做双比例 z 检验</span>
            </a-space>
          </div>

          <div class="panel run-panel">
            <a-space wrap>
              <a-input v-model="abRunIds.left" size="small" style="width: 200px" placeholder="左运行 Run ID" />
              <a-input v-model="abRunIds.right" size="small" style="width: 200px" placeholder="右运行 Run ID" />
              <a-button size="small" :loading="abRunsLoading" @click="compareRuns">按历史运行对比</a-button>
              <span class="small muted">直接复用两次已完成的运行结果，不重跑、不消耗 Token</span>
            </a-space>
          </div>

          <div v-if="ab" class="panel ab-result">
            <a-space wrap>
              <a-tag color="arcoblue">左 {{ ab.leftVersion }}：{{ ab.leftPassRate }}%（{{ ab.leftTotal }}）</a-tag>
              <a-tag color="purple">右 {{ ab.rightVersion }}：{{ ab.rightPassRate }}%（{{ ab.rightTotal }}）</a-tag>
              <a-tag :color="ab.delta >= 0 ? 'green' : 'red'">差异 {{ ab.delta >= 0 ? '+' : '' }}{{ ab.delta }}%</a-tag>
              <a-tag :color="ab.significant ? 'green' : 'gray'">
                {{ ab.significant ? '统计显著' : '不显著' }}（p={{ ab.pValue }}，z={{ ab.zScore }}）
              </a-tag>
            </a-space>
            <p class="small recommendation">{{ ab.recommendation }}</p>
            <a-table :data="ab.diffs" row-key="caseId" size="small" :pagination="{ pageSize: 10 }">
              <template #columns>
                <a-table-column title="用例" data-index="caseName" />
                <a-table-column title="左版" data-index="leftPassed" :width="80">
                  <template #cell="{ record }">
                    <a-tag size="small" :color="record.leftPassed ? 'green' : 'red'">
                      {{ record.leftPassed ? '通过' : '失败' }}
                    </a-tag>
                  </template>
                </a-table-column>
                <a-table-column title="右版" data-index="rightPassed" :width="80">
                  <template #cell="{ record }">
                    <a-tag size="small" :color="record.rightPassed ? 'green' : 'red'">
                      {{ record.rightPassed ? '通过' : '失败' }}
                    </a-tag>
                  </template>
                </a-table-column>
                <a-table-column title="变化" data-index="change" :width="110">
                  <template #cell="{ record }">
                    <a-tag size="small" :color="changeColor(record.change)">{{ record.change }}</a-tag>
                  </template>
                </a-table-column>
              </template>
            </a-table>
          </div>
          <a-empty v-else description="填写左右版本后开始对比" />
        </a-tab-pane>
      </a-tabs>
    </template>

    <!-- 用例编辑 -->
    <a-modal v-model:visible="caseVisible" :title="caseForm.id ? '编辑用例' : '新建用例'" width="640px" @ok="submitCase">
      <a-form :model="caseForm" layout="vertical">
        <a-form-item label="用例名称" required>
          <a-input v-model="caseForm.name" placeholder="如：查询上月华东区销售额" />
        </a-form-item>
        <a-form-item label="输入">
          <a-textarea v-model="caseForm.inputText" :auto-size="{ minRows: 2, maxRows: 4 }" placeholder="发给智能体的用户输入" />
        </a-form-item>
        <a-form-item label="期望输出">
          <a-textarea v-model="caseForm.expectText" :auto-size="{ minRows: 2, maxRows: 4 }" placeholder="留空表示只做冒烟（有非空回答即通过）" />
        </a-form-item>
        <div class="row3">
          <a-form-item label="评分标准">
            <a-select v-model="caseForm.scoring">
              <a-option value="精确">精确（完全一致）</a-option>
              <a-option value="包含">包含（期望片段出现）</a-option>
              <a-option value="正则">正则（期望当正则）</a-option>
              <a-option value="LLM">LLM（评委模型判定）</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="权重">
            <a-input-number v-model="caseForm.weight" :min="1" :max="100" />
          </a-form-item>
          <a-form-item label="难度">
            <a-select v-model="caseForm.difficulty" allow-clear>
              <a-option value="简单">简单</a-option>
              <a-option value="中等">中等</a-option>
              <a-option value="困难">困难</a-option>
            </a-select>
          </a-form-item>
        </div>
        <div class="row2">
          <a-form-item label="所属智能体">
            <a-select v-model="caseForm.agentId" allow-clear placeholder="留空 = 通用用例">
              <a-option v-for="item in agents" :key="item.id" :value="item.id">{{ item.name }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="状态">
            <a-radio-group v-model="caseForm.status" type="button" size="small">
              <a-radio value="启用">启用</a-radio>
              <a-radio value="停用">停用</a-radio>
            </a-radio-group>
          </a-form-item>
        </div>
      </a-form>
    </a-modal>

    <!-- 用例详情：排查失败用例时查看完整题面与期望输出 -->
    <a-modal v-model:visible="caseDetailVisible" title="用例详情" :footer="false" width="640px">
      <a-descriptions v-if="caseDetail" :column="1" size="small" bordered>
        <a-descriptions-item label="用例名称">{{ caseDetail.name }}</a-descriptions-item>
        <a-descriptions-item label="绑定智能体">{{ caseDetail.agentName || caseDetail.agentId || '通用' }}</a-descriptions-item>
        <a-descriptions-item label="分类">{{ caseDetail.category || '-' }}</a-descriptions-item>
        <a-descriptions-item label="来源">{{ caseDetail.sourceType === 'mcp' ? 'MCP 评估集' : '手工' }}</a-descriptions-item>
        <a-descriptions-item label="状态">{{ caseDetail.status }}</a-descriptions-item>
        <a-descriptions-item label="评分方式">{{ caseDetail.scoring }} · 权重 {{ caseDetail.weight }}</a-descriptions-item>
        <a-descriptions-item label="输入">
          <pre class="detail-pre">{{ caseDetail.inputText || '-' }}</pre>
        </a-descriptions-item>
        <a-descriptions-item label="期望输出">
          <pre class="detail-pre">{{ caseDetail.expectText || '（待补充）' }}</pre>
        </a-descriptions-item>
      </a-descriptions>
    </a-modal>

    <!-- MCP 评估集导入 -->
    <a-modal v-model:visible="mcpVisible" title="从 MCP Builder 评估集导入" width="560px" @ok="doImportMcp">
      <a-form layout="vertical">
        <a-form-item label="MCP 项目 ID" required>
          <a-input v-model="mcpForm.projectId" placeholder="在 MCP Builder 项目详情里可复制" />
        </a-form-item>
        <a-form-item label="绑定智能体">
          <a-select v-model="mcpForm.agentId" allow-clear placeholder="默认绑定当前选中的智能体">
            <a-option v-for="item in agents" :key="item.id" :value="item.id">{{ item.name }}</a-option>
          </a-select>
        </a-form-item>
        <a-alert type="info">
          重复导入只会跳过已存在题面，不会产生重复用例；评估集里期望输出为占位的条目会标记「待补充」。
        </a-alert>
      </a-form>
    </a-modal>

    <!-- JSON 导入 -->
    <a-modal v-model:visible="jsonVisible" title="导入用例 JSON" width="640px" @ok="doImportJson">
      <a-textarea v-model="jsonText" :auto-size="{ minRows: 10, maxRows: 18 }" placeholder='[{"name":"用例名","inputText":"输入","expectText":"期望","scoring":"包含"}]' />
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 评测运营页（T-M9-01 ~ T-M9-07 的前端落点）。
 *
 * 约定：
 * 1. 所有指标来自后端 os_eval_result 聚合，前端不做二次计算以免口径漂移；
 * 2. 降级必须显式可见：结果行标「降级」，批次汇总标「含降级」；
 * 3. 无用例时门禁显示「未覆盖」而不是「通过 100%」，避免误读为质量合格。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconImport, IconPlayCircle, IconSync } from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { Agent } from '@/types'
import {
  evalApi,
  type EvalAb,
  type EvalCase,
  type EvalCasePayload,
  type EvalGate,
  type EvalMetrics,
  type EvalResult,
  type EvalRunSummary
} from '@/api/eval'

const agents = ref<Agent[]>([])
const agentId = ref('')
const loading = ref(false)
const activeTab = ref('cases')

const cases = ref<EvalCase[]>([])
const caseKeyword = ref('')
const caseStatus = ref('')

const running = ref(false)
const scorer = ref('自动')
const judgeModel = ref('')
const runSummary = ref<EvalRunSummary | null>(null)

const metrics = ref<EvalMetrics | null>(null)
const metricDays = ref(30)
const gate = ref<EvalGate | null>(null)

const abLoading = ref(false)
const abLeft = ref('')
const abRight = ref('')
const ab = ref<EvalAb | null>(null)

const caseVisible = ref(false)
const caseForm = reactive<EvalCasePayload & { id?: string }>({
  id: undefined,
  name: '',
  agentId: undefined,
  inputText: '',
  expectText: '',
  scoring: '包含',
  weight: 1,
  difficulty: '中等',
  status: '启用',
  category: undefined
})

const mcpVisible = ref(false)
const mcpForm = reactive({ projectId: '', agentId: '' as string | undefined })
const jsonVisible = ref(false)
const jsonText = ref('')

const currentAgent = computed(() => agents.value.find(item => item.id === agentId.value))
const enabledCaseCount = computed(() => cases.value.filter(item => item.status === '启用').length)
const lastResults = computed<EvalResult[]>(() => runSummary.value?.results ?? [])

const statCards = computed(() => {
  const data = metrics.value
  return [
    { label: '准确率', value: data ? `${data.accuracy}%` : '—', hint: '通过用例 / 总用例', tone: toneOf(data?.accuracy, 80) },
    { label: '采纳率', value: data ? `${data.adoptRate}%` : '—', hint: '达标运行占比', tone: toneOf(data?.adoptRate, 80) },
    { label: '成功率', value: data ? `${data.successRate}%` : '—', hint: '模型调用成功占比', tone: toneOf(data?.successRate, 95) },
    { label: '平均耗时', value: data ? `${data.avgLatencyMs}ms` : '—', hint: '单用例平均', tone: '' },
    { label: '累计成本', value: data ? String(data.totalCost) : '—', hint: `Token ${data?.totalTokens ?? 0}`, tone: '' }
  ]
})

function toneOf(value: number | undefined, good: number): string {
  if (value === undefined) return ''
  return value >= good ? 'good' : 'warn'
}

function scoringColor(scoring: string): string {
  if (scoring === 'LLM') return 'purple'
  if (scoring === '正则') return 'arcoblue'
  if (scoring === '精确') return 'green'
  return 'gray'
}

function changeColor(change: string): string {
  if (change === '右版改善') return 'green'
  if (change === '右版退化') return 'red'
  return 'gray'
}

onMounted(async () => {
  await loadAgents()
})

async function loadAgents() {
  loading.value = true
  try {
    agents.value = await api.listAgents()
    if (!agentId.value && agents.value.length) {
      agentId.value = agents.value[0].id
    }
    if (agentId.value) {
      await onAgentChange()
    }
  } catch (error) {
    Message.error((error as Error).message)
  } finally {
    loading.value = false
  }
}

async function onAgentChange() {
  gate.value = null
  ab.value = null
  runSummary.value = null
  await Promise.all([loadCases(), loadMetrics()])
}

async function loadCases() {
  try {
    cases.value = await evalApi.cases({
      agentId: agentId.value || undefined,
      status: caseStatus.value || undefined,
      keyword: caseKeyword.value.trim() || undefined
    })
  } catch (error) {
    Message.error((error as Error).message)
    cases.value = []
  }
}

async function loadMetrics() {
  try {
    metrics.value = await evalApi.metrics({ agentId: agentId.value || undefined, days: metricDays.value })
  } catch (error) {
    Message.error((error as Error).message)
    metrics.value = null
  }
}

async function loadGate() {
  if (!agentId.value) return
  try {
    gate.value = await evalApi.gate(agentId.value)
  } catch (error) {
    Message.error((error as Error).message)
  }
}

function reload() {
  loadCases()
  loadMetrics()
  if (gate.value) loadGate()
}

/* ---------------- 用例维护 ---------------- */

function openCaseForm(record?: EvalCase) {
  if (record) {
    Object.assign(caseForm, {
      id: record.id,
      name: record.name,
      agentId: record.agentId ?? undefined,
      inputText: record.inputText ?? '',
      expectText: record.expectText ?? '',
      scoring: record.scoring,
      weight: record.weight,
      difficulty: record.difficulty ?? undefined,
      status: record.status,
      category: record.category ?? undefined
    })
  } else {
    Object.assign(caseForm, {
      id: undefined,
      name: '',
      agentId: agentId.value || undefined,
      inputText: '',
      expectText: '',
      scoring: '包含',
      weight: 1,
      difficulty: '中等',
      status: '启用',
      category: undefined
    })
  }
  caseVisible.value = true
}

async function submitCase() {
  if (!caseForm.name.trim()) {
    Message.warning('请填写用例名称')
    return
  }
  if (!caseForm.inputText.trim()) {
    Message.warning('请填写输入')
    return
  }
  try {
    const body: EvalCasePayload = {
      name: caseForm.name.trim(),
      agentId: caseForm.agentId || null,
      inputText: caseForm.inputText,
      expectText: caseForm.expectText || null,
      scoring: caseForm.scoring,
      weight: caseForm.weight,
      difficulty: caseForm.difficulty || null,
      status: caseForm.status,
      category: caseForm.category || null
    }
    if (caseForm.id) {
      await evalApi.updateCase(caseForm.id, body)
      Message.success('已保存')
    } else {
      await evalApi.createCase(body)
      Message.success('已创建')
    }
    caseVisible.value = false
    await loadCases()
  } catch (error) {
    Message.error((error as Error).message)
  }
}

async function removeCase(record: EvalCase) {
  try {
    await evalApi.deleteCase(record.id)
    Message.success('已删除')
    await loadCases()
  } catch (error) {
    Message.error((error as Error).message)
  }
}

function openImportMcp() {
  mcpForm.projectId = ''
  mcpForm.agentId = agentId.value || undefined
  mcpVisible.value = true
}

async function doImportMcp() {
  if (!mcpForm.projectId.trim()) {
    Message.warning('请填写 MCP 项目 ID')
    return
  }
  try {
    const result = await evalApi.importFromMcp({
      projectId: mcpForm.projectId.trim(),
      agentId: mcpForm.agentId || undefined
    })
    Message.success(result.notice)
    mcpVisible.value = false
    await loadCases()
  } catch (error) {
    Message.error((error as Error).message)
  }
}

function openImportJson() {
  jsonText.value = ''
  jsonVisible.value = true
}

async function doImportJson() {
  try {
    const result = await evalApi.importCases(jsonText.value, agentId.value || undefined)
    Message.success(result.notice)
    jsonVisible.value = false
    await loadCases()
  } catch (error) {
    Message.error((error as Error).message)
  }
}

async function doExport() {
  try {
    const text = await evalApi.exportCases()
    const blob = new Blob([text], { type: 'application/json;charset=utf-8' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = `eval-cases-${Date.now()}.json`
    link.click()
    URL.revokeObjectURL(link.href)
    Message.success('已导出')
  } catch (error) {
    Message.error((error as Error).message)
  }
}

/* ---------------- 执行 / 对比 ---------------- */

async function runEval() {
  if (!agentId.value) return
  running.value = true
  try {
    runSummary.value = await evalApi.run({
      agentId: agentId.value,
      scorer: scorer.value,
      judgeModel: judgeModel.value.trim() || undefined,
      runType: '回归'
    })
    Message.success(`评测完成：通过 ${runSummary.value.passed}/${runSummary.value.total}`)
    await Promise.all([loadMetrics(), loadGate()])
    activeTab.value = 'runs'
  } catch (error) {
    Message.error((error as Error).message)
  } finally {
    running.value = false
  }
}

async function runAb() {
  if (!agentId.value) return
  if (!abLeft.value.trim() || !abRight.value.trim()) {
    Message.warning('请填写左右版本')
    return
  }
  abLoading.value = true
  try {
    ab.value = await evalApi.ab({
      agentId: agentId.value,
      leftVersion: abLeft.value.trim(),
      rightVersion: abRight.value.trim()
    })
    Message.success('对比完成')
  } catch (error) {
    Message.error((error as Error).message)
  } finally {
    abLoading.value = false
  }
}

/* ================= 历史运行对比 / 用例详情 ================= */
const abRunIds = reactive({ left: '', right: '' })
const abRunsLoading = ref(false)
const caseDetail = ref<EvalCase | null>(null)
const caseDetailVisible = ref(false)

/** 直接复用两次历史运行的评分数据对比，不再重跑，避免重复消耗 Token */
async function compareRuns() {
  if (!abRunIds.left.trim() || !abRunIds.right.trim()) {
    Message.warning('请填写两次运行的 Run ID')
    return
  }
  abRunsLoading.value = true
  try {
    ab.value = await evalApi.abRuns({
      leftRunId: abRunIds.left.trim(),
      rightRunId: abRunIds.right.trim(),
      leftVersion: abLeft.value.trim() || undefined,
      rightVersion: abRight.value.trim() || undefined
    })
    Message.success('已按历史运行对比')
  } catch (error) {
    Message.error((error as Error).message)
  } finally {
    abRunsLoading.value = false
  }
}

/** 用例详情：查看完整提示词与期望答案，排查失败用例时使用 */
async function openCaseDetail(record: EvalCase) {
  try {
    caseDetail.value = await evalApi.caseDetail(record.id)
    caseDetailVisible.value = true
  } catch (error) {
    Message.error((error as Error).message)
  }
}
</script>

<style scoped>
.detail-pre { margin: 0; white-space: pre-wrap; word-break: break-word; font-family: var(--mono, monospace); font-size: 12.5px; max-height: 220px; overflow: auto; }
.eval { padding: 4px 0 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 12px; }
.page-head h1 { font-size: 20px; margin: 0 0 6px; }
.page-head p { margin: 0; max-width: 860px; line-height: 1.6; }
.acts { display: flex; gap: 8px; align-items: center; }
.stats { display: grid; grid-template-columns: repeat(5, 1fr); gap: 12px; margin-bottom: 16px; }
.stat-card { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 12px 14px; }
.stat-value { font-size: 22px; font-weight: 600; line-height: 1.3; }
.stat-value.good { color: rgb(var(--green-6)); }
.stat-value.warn { color: rgb(var(--orange-6)); }
.stat-label { font-size: 13px; color: var(--color-text-2); }
.stat-hint { margin-top: 2px; }
.filters { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; flex-wrap: wrap; }
.grow { flex: 1; }
.panel { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.panel-h { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.run-panel { margin-bottom: 12px; }
.run-summary { margin-top: 10px; }
.metric-grid { display: grid; grid-template-columns: 1.2fr 1fr; gap: 12px; }
.trend { display: flex; flex-direction: column; gap: 8px; }
.trend-row { display: grid; grid-template-columns: 92px 1fr 120px; align-items: center; gap: 10px; }
.trend-bar { height: 8px; background: var(--color-fill-2); border-radius: 4px; overflow: hidden; }
.trend-fill { height: 100%; background: rgb(var(--arcoblue-6)); }
.gate { margin-top: 4px; }
.gate.ok { border-color: rgb(var(--green-3)); }
.gate.block { border-color: rgb(var(--red-3)); }
.gate-head { display: flex; align-items: center; gap: 10px; }
.gate-msg { margin: 10px 0 8px; font-size: 14px; }
.gate-nums { display: flex; gap: 18px; flex-wrap: wrap; color: var(--color-text-3); }
.failed-list { margin-top: 10px; }
.ab-result { margin-top: 12px; }
.recommendation { margin: 10px 0 6px; color: var(--color-text-2); }
.row2 { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.row3 { display: grid; grid-template-columns: 1fr 100px 120px; gap: 12px; }
.case-name { font-weight: 500; }
.ellipsis { display: inline-block; max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.small { font-size: 12px; }
.muted { color: var(--color-text-3); }
.mono { font-family: var(--font-mono, ui-monospace, SFMono-Regular, Menlo, monospace); }
</style>
