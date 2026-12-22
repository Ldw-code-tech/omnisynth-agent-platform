<template>
  <div class="component-center">
    <div class="page-head">
      <div>
        <h1>组件管理</h1>
      </div>
    </div>

    <!-- 指标卡：来自后端 /catalog/stats，不再由前端本地聚合计算 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">
          通用组件
          <div class="stat-icon"><icon-apps /></div>
        </div>
        <div class="v">{{ stats.components }}<small>个</small></div>
      </div>
      <div class="stat-card">
        <div class="k">
          原子能力
          <div class="stat-icon"><icon-clock-circle /></div>
        </div>
        <div class="v">{{ stats.atoms }}<small>个</small></div>
      </div>
      <div class="stat-card">
        <div class="k">
          已上线
          <div class="stat-icon"><icon-check-circle /></div>
        </div>
        <div class="v">{{ stats.online }}<small>个</small></div>
      </div>
      <div class="stat-card">
        <div class="k">
          总调用
          <div class="stat-icon"><icon-thunderbolt /></div>
        </div>
        <div class="v">{{ stats.calls.toLocaleString() }}<small>次</small></div>
      </div>
    </div>

    <!-- 类型 + 分类两级筛选：按类型收窄后展示该类型的分类 chip，避免两级分类混排造成拥挤 -->
    <div class="panel mb16">
      <div class="filter-bar">
        <span class="small muted">类型</span>
        <a-radio-group v-model="kind" type="button" size="small">
          <a-radio value="全部">全部</a-radio>
          <a-radio value="通用组件">通用组件</a-radio>
          <a-radio value="原子能力">原子能力</a-radio>
          <a-radio value="技能">技能</a-radio>
        </a-radio-group>
        <a-button v-if="kind === '技能'" size="small" type="primary" @click="openCreateSkill">
          <template #icon><icon-plus /></template>新建技能
        </a-button>
        <a-button v-if="kind === '技能'" size="small" disabled>
          <template #icon><icon-message /></template>对话式孵化（即将开放）
        </a-button>
        <a-input
          v-if="kind === '技能'"
          v-model="skillKeyword"
          size="small"
          allow-clear
          placeholder="搜索技能名称 / @别名 / 触发条件"
          style="width: 260px"
        />
        <span class="small muted" style="margin-left: auto">共 {{ filtered.length }} 个</span>
      </div>
      <div v-if="activeCategories.length" class="filter-bar filter-bar-sub">
        <span class="small muted">分类筛选</span>
        <span
          v-for="c in activeCategories"
          :key="c"
          class="chip filter-chip"
          :class="{ primary: category === c }"
          @click="category = c"
        >
          {{ c }}<em>({{ countOf(c) }})</em>
        </span>
      </div>
    </div>

    <!-- 技能视图（T-M3-07）：数据来自 /skills 接口，卡片复用技能形态组件，不另建页面 -->
    <template v-if="kind === '技能'">
      <div v-if="!skillCards.length" class="panel empty-box">
        <template v-if="skillLoading">技能加载中…</template>
        <template v-else-if="skillKeyword">没有匹配「{{ skillKeyword }}」的技能</template>
        <template v-else>暂无技能，可在「通用组件」中选一个组件「升为技能」</template>
      </div>
      <div v-else class="comp-grid">
        <div v-for="s in skillCards" :key="s.componentId" class="panel comp-card">
          <div class="row between">
            <div class="row gap6 wrap">
              <span class="chip" :class="categoryClass(s.category)">{{ s.category }}</span>
              <span class="chip cyan kind-chip">{{ runtimeText(s.runtime) }}</span>
            </div>
            <span class="chip" :class="statusClass(s.status)"><span class="dot"></span>{{ s.status }}</span>
          </div>
          <div class="comp-name">
            {{ s.name }}
            <span class="mono small muted">{{ s.version }}</span>
            <span class="chip primary skill-chip">@{{ s.alias }}</span>
          </div>
          <p class="comp-desc">{{ s.description }}</p>
          <div v-if="s.triggers.length" class="skill-triggers">
            <span class="small muted">触发</span>
            <span v-for="t in s.triggers.slice(0, 3)" :key="t" class="chip">{{ t }}</span>
          </div>
          <div class="dep-row">
            <span class="small muted">契约</span>
            <span class="small">入参 {{ s.inputCount }} · 出参 {{ s.outputCount }}</span>
            <span v-if="s.skillDependencies.length" class="small muted" style="margin-left: auto">
              依赖 {{ s.skillDependencies.join('、') }}
            </span>
          </div>
          <div class="comp-foot">
            <span>调用 <b class="mono">{{ s.calls.toLocaleString() }}</b></span>
            <span>成功率 <b class="mono">{{ s.successRate }}%</b></span>
            <a-link @click="openSkillDetail(s)">详情 →</a-link>
          </div>
          <div class="comp-acts">
            <a-button size="small" @click="openSkillDetail(s)">查看详情</a-button>
            <a-button size="small" type="primary" @click="addSkill(s)">一键添加</a-button>
            <a-button
              v-if="s.status === '已上架'"
              size="small"
              status="warning"
              @click="changeSkillStatus(s, '已下架')"
            >下架</a-button>
            <a-button
              v-else-if="s.status === '已下架'"
              size="small"
              @click="changeSkillStatus(s, '待上架')"
            >恢复待上架</a-button>
          </div>
        </div>
      </div>
    </template>

    <!-- 统一卡片区：两类组件共用一套卡片，类型/分类/状态标签区分，原子能力额外展示引擎与 P95 -->
    <template v-else>
    <div v-if="!filtered.length" class="panel empty-box">该条件下暂无组件</div>
    <div v-else class="comp-grid">
      <div v-for="c in filtered" :key="c.key" class="panel comp-card">
        <div class="comp-title">
          <b class="comp-name">{{ c.name }}</b>
          <span class="mono small muted">{{ c.version }}</span>
          <span v-if="c.skillMeta" class="chip primary skill-chip">@{{ c.skillMeta.alias }}</span>
          <span class="chip" :class="statusClass(c.status)"><span class="dot"></span>{{ c.status }}</span>
        </div>
        <div class="comp-tags">
          <span class="chip" :class="c.kind === '原子能力' ? 'purple' : categoryClass(c.category)">{{
            c.category
          }}</span>
          <span class="chip kind-chip" :class="c.kind === '原子能力' ? 'cyan' : ''">{{ c.kind }}</span>
          <span v-if="c.skillMeta" class="chip primary kind-chip">技能</span>
        </div>
        <p class="comp-desc">{{ c.description }}</p>
        <div v-if="c.kind === '原子能力'" class="engine-row">
          <span class="small muted">引擎</span><span class="mono small">{{ c.engine }}</span>
          <span class="small muted" style="margin-left: auto">P95</span
          ><span class="mono small">{{ formatMs(c.p95) }}</span>
        </div>
        <div v-else class="dep-row">
          <span class="small muted">依赖</span>
          <span v-if="!c.dependencies?.length" class="small muted">无</span>
          <span v-for="d in c.dependencies" :key="d" class="chip">{{ d }}</span>
        </div>
        <div class="comp-foot">
          <span>调用 <b class="mono">{{ c.calls.toLocaleString() }}</b></span>
          <span>成功率 <b class="mono">{{ c.successRate }}%</b></span>
          <a-link @click="openDetail(c)">详情 →</a-link>
        </div>
        <div class="comp-acts">
          <a-button size="small" @click="openDetail(c)">查看详情</a-button>
          <a-button v-if="c.kind === '原子能力'" size="small" @click="openTest(c)">
            <template #icon><icon-play-arrow /></template>调用测试
          </a-button>
          <a-button size="small" type="primary" @click="quote(c)">一键引用</a-button>
          <a-button size="small" @click="openEdit(c)"><template #icon><icon-edit /></template>编辑</a-button>
          <a-button
            v-if="c.kind === '通用组件' && !c.skillMeta"
            size="small"
            @click="openSkill(c)"
          >
            <template #icon><icon-thunderbolt /></template>升为技能
          </a-button>
          <a-button size="small" status="danger" @click="removeComponent(c)">
            <template #icon><icon-delete /></template>删除
          </a-button>
        </div>
      </div>
    </div>
    </template>

    <!-- 技能详情抽屉（T-M3-07）：展示契约与触发条件，一键添加后解析 @别名 使用 -->
    <a-drawer v-model:visible="skillDetailVisible" title="技能详情" :width="440" :footer="false">
      <div v-if="skillSelected">
        <div class="row gap8 wrap mb8">
          <span class="chip" :class="categoryClass(skillSelected.category)">{{ skillSelected.category }}</span>
          <span class="chip" :class="statusClass(skillSelected.status)">{{ skillSelected.status }}</span>
          <span class="chip">{{ skillSelected.version }}</span>
          <span class="chip cyan kind-chip">{{ runtimeText(skillSelected.runtime) }}</span>
        </div>
        <div class="detail-name">
          {{ skillSelected.name }}
          <span class="chip primary skill-chip">@{{ skillSelected.alias }}</span>
        </div>
        <p class="detail-desc">{{ skillSelected.description }}</p>
        <div class="detail-block">
          <div class="detail-label">运行时目标</div>
          <div class="mono small">{{ skillSelected.runtimeTarget || '—' }}</div>
        </div>
        <div class="detail-block">
          <div class="detail-label">触发条件</div>
          <div v-if="!skillSelected.triggers.length" class="small muted">未声明</div>
          <div v-else class="row gap6 wrap">
            <span v-for="t in skillSelected.triggers" :key="t" class="chip">{{ t }}</span>
          </div>
        </div>
        <div class="detail-block">
          <div class="detail-label">输入契约（{{ skillSelected.inputCount }}）</div>
          <div class="small muted">由 SKILL.md 定义，执行前后端会校验必填项</div>
        </div>
        <div class="detail-block">
          <div class="detail-label">运行指标</div>
          <div class="small">
            调用 <b class="mono">{{ skillSelected.calls.toLocaleString() }}</b> 次 · 成功率
            <b class="mono">{{ skillSelected.successRate }}%</b>
          </div>
        </div>
        <a-button long type="primary" style="margin-top: 16px" @click="addSkill(skillSelected)">
          一键添加
        </a-button>
      </div>
    </a-drawer>

    <!-- 详情抽屉：统一展示两类的差异字段（依赖 / 引擎·P95）与引用配置 -->
    <a-drawer v-model:visible="detailVisible" title="组件详情" :width="460" :footer="false">
      <div v-if="selected">
        <div class="row gap8 wrap mb8">
          <span class="chip" :class="selected.kind === '原子能力' ? 'purple' : categoryClass(selected.category)">{{
            selected.category
          }}</span>
          <span class="chip" :class="statusClass(selected.status)">{{ selected.status }}</span>
          <span class="chip">{{ selected.version }}</span>
          <span class="chip kind-chip" :class="selected.kind === '原子能力' ? 'cyan' : ''">{{
            selected.kind
          }}</span>
        </div>
        <div class="detail-name">{{ selected.name }}</div>
        <p class="detail-desc">{{ selected.description }}</p>

        <div class="usage-grid">
          <div class="usage-item">
            <span>累计调用</span>
            <b class="mono">{{ selected.calls.toLocaleString() }}</b>
          </div>
          <div class="usage-item">
            <span>成功率</span>
            <b class="mono">{{ selected.successRate }}%</b>
          </div>
          <div class="usage-item">
            <span>最近更新</span>
            <b class="mono">{{ selected.updatedAt || '—' }}</b>
          </div>
        </div>

        <div v-if="selected.kind === '原子能力'" class="mt16">
          <div class="small strong mb8">引擎与性能</div>
          <div class="row gap8 wrap">
            <span class="chip">引擎：{{ selected.engine }}</span>
            <span class="chip">P95：{{ formatMs(selected.p95) }}</span>
          </div>
        </div>

        <div v-if="selected.kind === '通用组件'" class="mt16">
          <div class="small strong mb8">依赖组件</div>
          <div class="row gap6 wrap">
            <span v-if="!selected.dependencies?.length" class="small muted">无依赖</span>
            <span v-for="d in selected.dependencies" :key="d" class="chip primary">{{ d }}</span>
          </div>
        </div>

        <!-- 技能形态信息（T-M3-03）：同一组件补了 skillMeta 后在此展示，不额外开页面 -->
        <div v-if="selected.skillMeta" class="mt16">
          <div class="small strong mb8">技能配置</div>
          <div class="row gap6 wrap mb8">
            <span class="chip primary">@{{ selected.skillMeta.alias }}</span>
            <span class="chip">{{ runtimeLabel(selected.skillMeta.runtime) }}</span>
            <span v-if="targetOf(selected.skillMeta)" class="chip mono">{{ targetOf(selected.skillMeta) }}</span>
          </div>
          <div v-if="selected.skillMeta.triggers?.length" class="row gap6 wrap mb8">
            <span class="small muted">触发</span>
            <span v-for="t in selected.skillMeta.triggers" :key="t" class="chip">{{ t }}</span>
          </div>
          <div v-if="selected.skillMeta.inputs?.length" class="small muted">
            输入 {{ selected.skillMeta.inputs.length }} 项 · 输出
            {{ selected.skillMeta.outputs?.length || 0 }} 项
          </div>
        </div>

        <div class="mt16">
          <div class="small strong mb8">引用配置</div>
          <pre class="code-block">{{ referenceConfig }}</pre>
        </div>

        <div class="row gap8 mt16">
          <a-button type="primary" style="flex: 1" @click="quote(selected)">
            <template #icon><icon-copy /></template>一键引用
          </a-button>
          <a-button v-if="selected.kind === '原子能力'" style="flex: 1" @click="openTest(selected)">
            <template #icon><icon-play-arrow /></template>调用测试
          </a-button>
        </div>
      </div>
    </a-drawer>

    <!-- 调用测试弹窗（由原子组件库迁入）：输入 JSON 入参 → 校验 → 模拟引擎返回与耗时 -->
    <a-modal
      v-model:visible="testVisible"
      :title="`调用测试 · ${testComponent?.name || ''}`"
      :width="640"
      :footer="false"
    >
      <div v-if="testComponent" class="test-body">
        <div class="notice info">
          <icon-info-circle />
          {{ testComponent.kind }} · {{ testComponent.category }} · 版本 {{ testComponent.version }}{{
            testComponent.engine ? ` · 引擎 ${testComponent.engine}` : ''
          }}{{ testComponent.p95 ? ` · P95 ${formatMs(testComponent.p95)}` : '' }}。当前为演示环境，不产生真实调用。
        </div>
        <div class="row between mb8">
          <b class="small">入参 JSON</b>
          <a-link @click="resetInput">恢复示例</a-link>
        </div>
        <a-textarea
          v-model="testInput"
          :rows="8"
          placeholder="请输入 JSON 入参"
          :style="{ fontFamily: 'JetBrains Mono, Consolas, monospace', fontSize: '12px' }"
        />
        <div class="row between mt12">
          <span class="small muted">请保持合法 JSON，字段名与组件契约一致</span>
          <a-button type="primary" :loading="running" @click="runTest">
            <template #icon><icon-play-arrow /></template>发送请求
          </a-button>
        </div>

        <template v-if="testResult">
          <a-divider />
          <div class="row between mb8">
            <b class="small">执行结果</b>
            <span class="chip success">耗时 {{ testCost }} ms</span>
          </div>
          <pre class="code-block">{{ testResult }}</pre>
        </template>
      </div>
    </a-modal>

    <!-- 升为技能（T-M3-03）：粘贴 SKILL.md 后写回同一组件，不新建技能记录 -->
    <a-modal
      v-model:visible="skillVisible"
      :title="`升为技能 · ${skillTarget?.name || ''}`"
      :width="680"
      :footer="false"
    >
      <div v-if="skillTarget" class="test-body">
        <div class="notice info">
          <icon-info-circle />
          SKILL.md 解析出的技能配置将写入组件 <b>{{ skillTarget.name }}</b>（{{ skillTarget.id }}），
          组件本身、调用量与引用关系均保持不变。
        </div>
        <div class="row between mb8">
          <b class="small">SKILL.md 内容</b>
          <a-link @click="skillContent = skillTemplate">填入模板</a-link>
        </div>
        <a-textarea
          v-model="skillContent"
          :rows="14"
          placeholder="粘贴 SKILL.md，或点右上角「填入模板」"
          :style="{ fontFamily: 'JetBrains Mono, Consolas, monospace', fontSize: '12px' }"
        />
        <div v-if="skillWarnings.length" class="notice warning mt12">
          <div v-for="w in skillWarnings" :key="w">{{ w }}</div>
        </div>
        <div class="row between mt12">
          <span class="small muted">解析失败会提示具体行号与字段名，修正后重试即可</span>
          <a-button type="primary" :loading="skillSubmitting" @click="submitSkill">解析并升为技能</a-button>
        </div>
      </div>
    </a-modal>

    <!-- 新建技能（T-M3-09）：表单校验通过后才能提交，右侧实时预览 SKILL.md，创建即所见 -->
    <a-modal v-model:visible="createSkillVisible" title="新建技能" :width="880" :footer="false" unmount-on-close>
      <div class="create-skill">
        <div class="form-side">
          <a-form :model="createSkillForm" layout="vertical">
            <div class="row gap8">
              <a-form-item label="技能名称" required style="flex: 1">
                <a-input v-model="createSkillForm.name" :max-length="40" placeholder="如：图表生成" />
              </a-form-item>
              <a-form-item label="@别名" required style="width: 200px">
                <a-input v-model="createSkillForm.alias" :max-length="30" placeholder="如：图表" />
              </a-form-item>
            </div>
            <div class="row gap8">
              <a-form-item label="分类" required style="flex: 1">
                <a-select v-model="createSkillForm.category">
                  <a-option v-for="c in COMPONENT_CATEGORIES" :key="c" :value="c">{{ c }}</a-option>
                </a-select>
              </a-form-item>
              <a-form-item label="运行时" required style="width: 180px">
                <a-select v-model="createSkillForm.runtime">
                  <a-option value="ATOM">原子能力</a-option>
                  <a-option value="WORKFLOW">工作流</a-option>
                  <a-option value="TOOL">工具</a-option>
                </a-select>
              </a-form-item>
            </div>
            <a-form-item :label="targetLabel" required>
              <a-input v-model="createSkillForm.target" :placeholder="targetPlaceholder" />
            </a-form-item>
            <a-form-item label="触发条件（回车添加）">
              <a-input-tag v-model="createSkillForm.triggers" placeholder="如：画图、折线图" />
            </a-form-item>
            <a-form-item label="描述">
              <a-textarea
                v-model="createSkillForm.description"
                :max-length="500"
                :auto-size="{ minRows: 2, maxRows: 4 }"
                placeholder="说明这个技能解决什么问题、在什么场景下使用"
              />
            </a-form-item>
          </a-form>
          <div v-if="createSkillErrors.length" class="notice warning">
            <div v-for="e in createSkillErrors" :key="e">{{ e }}</div>
          </div>
        </div>
        <div class="preview-side">
          <div class="row between mb8">
            <b class="small">SKILL.md 预览</b>
            <span class="small muted">由表单实时生成</span>
          </div>
          <pre class="preview-box">{{ createSkillMd }}</pre>
          <a-button long type="primary" :loading="createSkillSubmitting" @click="submitCreateSkill">
            创建技能
          </a-button>
        </div>
      </div>
    </a-modal>

    <!-- 编辑弹窗：通用组件与原子能力共用，差异字段（依赖 / 引擎·P95）按类型展示 -->
    <a-modal v-model:visible="editVisible" :title="`编辑${editForm.kind}`" :width="560" @before-ok="submitEdit">
      <a-form :model="editForm" layout="vertical">
        <div class="row gap8">
          <a-form-item label="名称" required style="flex: 1">
            <a-input v-model="editForm.name" :max-length="120" allow-clear />
          </a-form-item>
          <a-form-item label="分类" required style="width: 180px">
            <a-select v-model="editForm.category">
              <a-option v-for="c in editCategories" :key="c" :value="c">{{ c }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <div class="row gap8">
          <a-form-item label="版本" style="flex: 1">
            <a-input v-model="editForm.version" :max-length="16" allow-clear />
          </a-form-item>
          <a-form-item label="状态" style="width: 180px">
            <a-select v-model="editForm.status">
              <a-option v-for="s in statusOptions" :key="s" :value="s">{{ s }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item v-if="editForm.kind === '通用组件'" label="依赖组件（逗号分隔）">
          <a-input v-model="editForm.dependencies" allow-clear placeholder="如：向量检索, 权限校验" />
        </a-form-item>
        <div v-if="editForm.kind === '原子能力'" class="row gap8">
          <a-form-item label="引擎" style="flex: 1">
            <a-input v-model="editForm.engine" :max-length="80" allow-clear />
          </a-form-item>
          <a-form-item label="P95（毫秒）" style="width: 180px">
            <a-input-number v-model="editForm.p95" :min="0" style="width: 100%" />
          </a-form-item>
        </div>
        <a-form-item label="描述">
          <a-textarea v-model="editForm.description" :max-length="500" :auto-size="{ minRows: 2, maxRows: 4 }" />
        </a-form-item>
        <div class="small muted">调用次数、成功率等运行指标由平台自动维护，此处不可编辑。</div>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / 组件管理
 * 页面职责：统一承载通用组件与原子能力两类可复用单元，提供检索、详情、引用配置与调用测试。
 *           原「原子组件库」已并入本页，避免两个入口的功能重复。
 * 用户场景：开发者在搭建智能体或工作流前检索可复用能力，并用示例 JSON 验证输入契约与返回结构。
 * 数据来源：api.listComponents() 与 api.listAtoms() 并发读取，映射为统一的 UnifiedComponent 展示模型。
 * 关键交互：类型/分类两级筛选、卡片详情抽屉、一键引用、原子调用测试（真实执行并回显耗时与输出）。
 * 二期变化：T-M3-04 起原子调用测试走真实链路，不再返回演示响应；通用组件无独立运行时，仅提示去工作流编排。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconApps,
  IconCheckCircle,
  IconClockCircle,
  IconCopy,
  IconDelete,
  IconEdit,
  IconInfoCircle,
  IconMessage,
  IconPlayArrow,
  IconPlus,
  IconThunderbolt,
} from '@arco-design/web-vue/es/icon'
import { api, type CatalogStatsView, type SkillCardView, type SkillSquareView } from '@/api'
import type { ComponentItem, AtomComponent, SkillMeta } from '@/types'

/** 统一展示模型：把两类组件的共有字段拉平，差异字段按需可选 */
interface UnifiedComponent {
  key: string
  id: string
  kind: '通用组件' | '原子能力'
  category: string
  version: string
  name: string
  description: string
  calls: number
  successRate: number
  status: string
  updatedAt?: string
  dependencies?: string[]
  engine?: string
  p95?: number
  /** 技能元数据：有值即技能形态，卡片与详情都要显性标注 */
  skillMeta?: SkillMeta | null
}

type KindFilter = '全部' | UnifiedComponent['kind'] | '技能'

const COMPONENT_CATEGORIES: ComponentItem['category'][] = [
  'RAG',
  '工具适配',
  'HITL',
  '安全脱敏',
  '多模态',
  '留痕审计',
]
const ATOM_CATEGORIES: AtomComponent['category'][] = ['知识问答', '内容生成', '审核检测', '数据分析']

// 两类组件合并后的全量清单；统计、筛选、详情均从该列表派生
const all = ref<UnifiedComponent[]>([])
const kind = ref<KindFilter>('全部')
const category = ref('全部')

/** 分类选项随类型切换；「全部」类型下不展示分类行，避免十一个分类挤在一起 */
const categories = computed(() => {
  if (kind.value === '通用组件') return COMPONENT_CATEGORIES
  if (kind.value === '原子能力') return ATOM_CATEGORIES
  return []
})

/**
 * 技能视图的分类选项（T-M3-07）：技能没有固定分类枚举，
 * 直接取后端聚合结果，避免前端硬编码与存量组件对不上。
 */
const activeCategories = computed(() => {
  if (kind.value === '技能') return Object.keys(skillSquare.value.categoryCounts)
  return categories.value
})

/** 先按类型收窄，再按分类过滤；技能视图走独立接口，不参与组件过滤 */
const byKind = computed(() =>
  kind.value === '全部' ? all.value : all.value.filter((c) => c.kind === kind.value),
)
const filtered = computed(() => {
  if (kind.value === '技能') return []
  return category.value === '全部' ? byKind.value : byKind.value.filter((c) => c.category === category.value)
})

/** 切换类型时重置分类，防止沿用上一类型的分类导致结果为空 */
watch(kind, (v) => {
  category.value = '全部'
  if (v === '技能') loadSkills()
})

/* ---------------- 技能广场（T-M3-06 / T-M3-07） ---------------- */

const skillSquare = ref<SkillSquareView>({
  total: 0,
  categoryCounts: {},
  items: [],
})
const skillKeyword = ref('')
const skillLoading = ref(false)
const skillDetailVisible = ref(false)
const skillSelected = ref<SkillCardView | null>(null)

/** 关键字与分类在前端二次过滤，保证输入即时响应；分类计数仍用后端全量口径 */
const skillCards = computed(() =>
  skillSquare.value.items.filter((s) => {
    if (category.value !== '全部' && s.category !== category.value) return false
    const kw = skillKeyword.value.trim().toLowerCase()
    if (!kw) return true
    return (
      s.name.toLowerCase().includes(kw) ||
      (s.alias || '').toLowerCase().includes(kw) ||
      (s.description || '').toLowerCase().includes(kw) ||
      s.triggers.some((t) => t.toLowerCase().includes(kw))
    )
  }),
)

async function loadSkills() {
  skillLoading.value = true
  try {
    skillSquare.value = await api.listSkills()
  } catch (e) {
    Message.error((e as Error).message || '技能广场加载失败')
  } finally {
    skillLoading.value = false
  }
}

/** 运行时类型中文化：后端返回枚举名，界面不直接暴露英文 */
function runtimeText(runtime: string | null): string {
  const map: Record<string, string> = { ATOM: '原子能力', WORKFLOW: '工作流', TOOL: '工具' }
  return runtime ? (map[runtime] ?? runtime) : '未配置'
}

function openSkillDetail(s: SkillCardView) {
  skillSelected.value = s
  skillDetailVisible.value = true
}

/** 一键添加：复制 @别名 到剪贴板，并提示在对话 / 工作流中使用 */
async function addSkill(s: SkillCardView) {
  const ref = `@${s.alias}`
  try {
    await navigator.clipboard.writeText(ref)
    Message.success(`已添加「${s.name}」，引用标识 ${ref} 已复制，可直接在对话或工作流中使用`)
  } catch {
    Message.success(`已添加「${s.name}」，引用标识 ${ref}（复制失败，请手动输入）`)
  }
}

/** 上下架：已上架技能必须先下架才能删除，重新上架走审批而不是这里直接切换 */
async function changeSkillStatus(s: SkillCardView, status: '已下架' | '待上架') {
  try {
    await api.changeSkillStatus(s.componentId, status)
    Message.success(status === '已下架' ? `「${s.name}」已下架` : `「${s.name}」已退回待上架，请重新提交审批`)
    await Promise.all([loadSkills(), refreshStats()])
  } catch (e) {
    Message.error((e as Error).message || '状态变更失败')
  }
}

// 头部统计：由后端 /catalog/stats 提供，编辑/删除后同步刷新
const stats = ref<CatalogStatsView>({ components: 0, atoms: 0, online: 0, calls: 0 })

async function refreshStats() {
  try {
    stats.value = await api.catalogStats()
  } catch (e) {
    Message.error((e as Error).message || '组件统计加载失败')
  }
}

/** 当前类型下的分类计数 */
function countOf(c: string): number {
  if (kind.value === '技能') return skillSquare.value.categoryCounts[c] ?? 0
  return byKind.value.filter((item) => item.category === c).length
}

/** 分类配色：通用组件沿用能力域配色，原子能力四类用紫色系区分 */
function categoryClass(c: string): string {
  const map: Record<string, string> = {
    RAG: 'primary',
    工具适配: 'cyan',
    HITL: 'warning',
    安全脱敏: 'danger',
    多模态: 'purple',
    留痕审计: '',
  }
  return map[c] ?? ''
}

/** 状态配色：可用态成功色、评审/灰度态告警色、下线/维护态中性色 */
function statusClass(s: string): string {
  if (s === '已上架' || s === '可用') return 'success'
  if (s === '待上架' || s === '灰度') return 'warning'
  if (s === '已下架' || s === '维护中') return 'danger'
  return ''
}

/** 耗时格式化：超过 1 秒转成秒并保留一位小数 */
function formatMs(ms = 0): string {
  return ms >= 1000 ? `${(ms / 1000).toFixed(1)} s` : `${ms} ms`
}

/* ---------------- 详情与引用 ---------------- */
const detailVisible = ref(false)
const selected = ref<UnifiedComponent | null>(null)

const referenceConfig = computed(() => (selected.value ? buildReference(selected.value) : ''))

/** 生成引用配置：差异字段随类型加入，避免把运行指标带入节点配置 */
function buildReference(item: UnifiedComponent): string {
  const config: Record<string, unknown> = {
    componentId: item.id,
    name: item.name,
    version: item.version,
    kind: item.kind,
    category: item.category,
  }
  if (item.kind === '通用组件') config.dependencies = item.dependencies ?? []
  else {
    config.engine = item.engine
    config.p95 = item.p95
  }
  return JSON.stringify(config, null, 2)
}

function openDetail(item: UnifiedComponent) {
  selected.value = item
  detailVisible.value = true
}

/** 一键引用：复制 JSON 配置到剪贴板，供工作流节点或智能体配置粘贴使用 */
async function quote(item: UnifiedComponent) {
  const config = buildReference(item)
  try {
    await navigator.clipboard.writeText(config)
  } catch {
    // 非 HTTPS 或浏览器禁用剪贴板时静默降级，仍提示配置已生成
  }
  Message.success(`已复制「${item.name}」的引用配置，可粘贴到工作流节点中使用`)
}

/* ---------------- 调用测试 ---------------- */
const testVisible = ref(false)
const testComponent = ref<UnifiedComponent | null>(null)
const testInput = ref('')
const testResult = ref('')
const testCost = ref(0)
const running = ref(false)

/** 按分类内置合法示例入参；无专属示例的通用组件用兜底结构 */
function sampleInput(category: string): string {
  const samples: Record<string, unknown> = {
    知识问答: { question: '外部会议接待的费用标准是多少？', topK: 5, rerank: true },
    内容生成: { prompt: '为一季度经营分析会撰写 200 字会议纪要', maxTokens: 512, temperature: 0.3 },
    审核检测: { content: '请审核这段对外宣传文案是否包含绝对化用语', modalities: ['text'] },
    数据分析: { dataset: 'sales_2026_q1.xlsx', question: '按区域统计销售额并找出异常增长点' },
    RAG: { query: '请检索制度库中的接待标准', topK: 5 },
    工具适配: { tool: 'web_search', arguments: { query: '今日天气' } },
    HITL: { action: 'approve', operator: 'liudong', comment: '确认通过' },
    安全脱敏: { text: '联系人电话 13800138000', rules: ['phone'] },
    多模态: { image: 'demo.png', prompt: '描述图片内容' },
    留痕审计: { traceId: 'trace-demo', action: 'query' },
  }
  return JSON.stringify(samples[category] ?? { query: '示例输入', options: {} }, null, 2)
}

function openTest(item: UnifiedComponent) {
  testComponent.value = item
  testResult.value = ''
  testCost.value = 0
  testInput.value = sampleInput(item.category)
  testVisible.value = true
}

/** 恢复示例：仅重置入参，不清空已展示的执行结果，方便对比修改前后的返回 */
function resetInput() {
  if (testComponent.value) testInput.value = sampleInput(testComponent.value.category)
}

/**
 * 发送测试（T-M3-04）：原子能力走真实执行链路（知识库检索 / 模型路由），
 * 通用组件没有独立运行时，仍只校验入参契约并给出说明，不再伪造业务结果。
 */
async function runTest() {
  const item = testComponent.value
  if (!item) return
  let parsed: unknown
  try {
    parsed = JSON.parse(testInput.value)
  } catch {
    Message.error('入参不是合法 JSON，请检查格式后重试')
    return
  }
  if (item.kind !== '原子能力') {
    Message.warning('通用组件无独立运行时，请在工作流中编排后测试')
    return
  }
  running.value = true
  testResult.value = ''
  try {
    const result = await api.runAtom(item.id, parsed as Record<string, unknown>)
    testResult.value = JSON.stringify(
      {
        atom: result.atomName,
        category: result.category,
        model: result.modelRef,
        hits: result.hitCount,
        output: result.output,
      },
      null,
      2
    )
    testCost.value = result.costMs
    Message.success(`「${item.name}」执行成功`)
    refreshStats()
  } catch (e) {
    testResult.value = JSON.stringify({ error: (e as Error).message || '执行失败' }, null, 2)
    Message.error((e as Error).message || '执行失败')
  } finally {
    running.value = false
  }
}

/** 拉取两类组件并映射为统一模型；前缀避免两类 id 相同时 key 冲突 */
async function loadCatalog() {
  const [components, atoms] = await Promise.all([api.listComponents(), api.listAtoms()])
  all.value = [
    ...components.map((c) => ({
      key: `c-${c.id}`,
      id: c.id,
      kind: '通用组件' as const,
      category: c.category,
      name: c.name,
      version: c.version,
      description: c.description,
      calls: c.calls,
      successRate: c.successRate,
      status: c.status,
      updatedAt: c.updatedAt,
      dependencies: c.dependencies,
      skillMeta: c.skillMeta ?? null,
    })),
    ...atoms.map((a) => ({
      key: `a-${a.id}`,
      id: a.id,
      kind: '原子能力' as const,
      category: a.category,
      name: a.name,
      version: a.version,
      description: a.description,
      calls: a.calls,
      successRate: a.successRate,
      status: a.status,
      engine: a.engine,
      p95: a.p95,
    })),
  ]
}

/* ---------------- 升为技能（T-M3-03） ---------------- */
const skillVisible = ref(false)
const skillTarget = ref<UnifiedComponent | null>(null)
const skillContent = ref('')
const skillWarnings = ref<string[]>([])
const skillSubmitting = ref(false)

/** 运行时类型的中文标签，避免页面直接暴露枚举值 */
function runtimeLabel(runtime?: SkillMeta['runtime']): string {
  const map: Record<string, string> = { ATOM: '运行时：原子', WORKFLOW: '运行时：工作流', TOOL: '运行时：工具' }
  return runtime ? map[runtime] ?? runtime : '运行时未配置'
}

/** 执行目标：三类运行时各取一个字段，页面上统一成一行展示 */
function targetOf(meta: SkillMeta): string {
  return meta.atomId || meta.workflowId || meta.toolName || ''
}

const skillTemplate = computed(() => {
  const item = skillTarget.value
  if (!item) return ''
  return `---
alias: ${item.name}
version: ${item.version}
runtime: atom
atomId: atom-id-待填写
---

## 描述
${item.description || '说明这个技能解决什么问题、在什么场景下使用。'}

## 用法
在对话中输入 @${item.name} 即可调用。

## 触发条件
- 关键词一
- 关键词二

## 输入
| 字段 | 类型 | 必填 | 说明 | 示例 |
| --- | --- | --- | --- | --- |
| query | string | 是 | 用户问题 | 帮我看下近一周数据 |

## 输出
| 字段 | 类型 | 必填 | 说明 | 示例 |
| --- | --- | --- | --- | --- |
| answer | string | 是 | 处理结果 | 已汇总完成 |
`
})

function openSkill(item: UnifiedComponent) {
  skillTarget.value = item
  skillContent.value = ''
  skillWarnings.value = []
  skillVisible.value = true
}

/** 提交：解析结果与告警一并回显，失败时保留原文便于按行号修正 */
async function submitSkill() {
  const item = skillTarget.value
  if (!item) return
  if (!skillContent.value.trim()) {
    Message.warning('请先粘贴 SKILL.md 内容')
    return
  }
  skillSubmitting.value = true
  try {
    const result = await api.upgradeComponentToSkill(item.id, skillContent.value, true)
    skillWarnings.value = result.warnings || []
    await loadCatalog()
    refreshStats()
    Message.success(`「${item.name}」已升为技能 @${result.skillMeta.alias}`)
    skillVisible.value = false
  } catch (e) {
    Message.error((e as Error).message || '技能解析失败')
  } finally {
    skillSubmitting.value = false
  }
}

/* ---------------- 新建技能（T-M3-09） ---------------- */
const createSkillVisible = ref(false)
const createSkillSubmitting = ref(false)
const createSkillErrors = ref<string[]>([])
const createSkillForm = reactive({
  name: '',
  alias: '',
  category: '工具适配' as string,
  runtime: 'ATOM' as 'ATOM' | 'WORKFLOW' | 'TOOL',
  target: '',
  triggers: [] as string[],
  description: '',
})

/** 执行目标字段随运行时变化，标签与占位符同步，避免用户按原子 ID 填工作流 ID */
const targetLabel = computed(() => {
  const map = { ATOM: '原子能力 ID', WORKFLOW: '工作流 ID', TOOL: '工具（服务#工具名）' }
  return map[createSkillForm.runtime]
})
const targetPlaceholder = computed(() => {
  const map = {
    ATOM: '如：atom-qa-001',
    WORKFLOW: '如：wf-20260301-001',
    TOOL: '如：svc-7#web_fetch',
  }
  return map[createSkillForm.runtime]
})

/** 表单 → SKILL.md：结构与解析器约定一致（代码块围栏 + 字段表），保证可被原样解析回来 */
const createSkillMd = computed(() => {
  const f = createSkillForm
  const triggers = f.triggers.length ? f.triggers.map((t) => `- ${t}`).join('\n') : '- 待补充'
  const runtimeKey = f.runtime.toLowerCase()
  const targetKey = f.runtime === 'ATOM' ? 'atomId' : f.runtime === 'WORKFLOW' ? 'workflowId' : 'toolName'
  return [
    '---',
    `alias: ${f.alias || '待填写'}`,
    'version: v1.0',
    `runtime: ${runtimeKey}`,
    `${targetKey}: ${f.target || '待填写'}`,
    '---',
    '',
    '## 描述',
    f.description || '待补充技能说明。',
    '',
    '## 用法',
    `在对话或工作流中输入 @${f.alias || '别名'} 即可调用。`,
    '',
    '## 触发条件',
    triggers,
    '',
    '## 输入',
    '| 字段 | 类型 | 必填 | 说明 | 示例 |',
    '| --- | --- | --- | --- | --- |',
    '| query | string | 是 | 用户问题 | 帮我看下近一周数据 |',
    '',
    '## 输出',
    '| 字段 | 类型 | 必填 | 说明 | 示例 |',
    '| --- | --- | --- | --- | --- |',
    '| answer | string | 是 | 处理结果 | 已汇总完成 |',
    ''
  ].join('\n')
})

/** 前端预校验：必填项、别名格式、执行目标缺失逐条列出，不靠后端 400 才发现 */
function validateCreateSkill(): boolean {
  const f = createSkillForm
  const errors: string[] = []
  if (!f.name.trim()) errors.push('请填写技能名称')
  if (!f.alias.trim()) errors.push('请填写 @别名')
  else if (/\s/.test(f.alias)) errors.push('@别名不能包含空格')
  if (!f.target.trim()) errors.push(`请填写${targetLabel.value}`)
  if (f.runtime === 'TOOL' && !f.target.includes('#')) {
    errors.push('工具运行时需按「服务#工具名」填写，如 svc-7#web_fetch')
  }
  createSkillErrors.value = errors
  return errors.length === 0
}

function openCreateSkill() {
  createSkillForm.name = ''
  createSkillForm.alias = ''
  createSkillForm.category = '工具适配'
  createSkillForm.runtime = 'ATOM'
  createSkillForm.target = ''
  createSkillForm.triggers = []
  createSkillForm.description = ''
  createSkillErrors.value = []
  createSkillVisible.value = true
}

/** 提交：走 /skills/import 创建新组件，别名冲突由后端 409 提示 */
async function submitCreateSkill() {
  if (!validateCreateSkill()) return
  createSkillSubmitting.value = true
  try {
    const result = await api.importSkill(createSkillMd.value, false)
    await loadCatalog()
    refreshStats()
    await loadSkills()
    Message.success(`技能「${createSkillForm.name}」已创建，引用标识 @${result.skillMeta.alias}`)
    createSkillVisible.value = false
  } catch (e) {
    Message.error((e as Error).message || '技能创建失败')
  } finally {
    createSkillSubmitting.value = false
  }
}

/* ---------------- 编辑 / 删除 ---------------- */
const editVisible = ref(false)
const editForm = reactive({
  id: '',
  kind: '通用组件' as UnifiedComponent['kind'],
  name: '',
  category: '',
  version: '',
  status: '',
  description: '',
  dependencies: '',
  engine: '',
  p95: 0,
})

/** 编辑分类选项随类型切换 */
const editCategories = computed(() =>
  editForm.kind === '通用组件' ? COMPONENT_CATEGORIES : ATOM_CATEGORIES,
)

/** 状态选项随类型切换：通用组件走上架态，原子能力走可用态 */
const statusOptions = computed(() =>
  editForm.kind === '通用组件' ? ['已上架', '待上架', '已下架'] : ['可用', '灰度', '维护中'],
)

function openEdit(item: UnifiedComponent) {
  editForm.id = item.id
  editForm.kind = item.kind
  editForm.name = item.name
  editForm.category = item.category
  editForm.version = item.version
  editForm.status = item.status
  editForm.description = item.description
  editForm.dependencies = (item.dependencies || []).join(', ')
  editForm.engine = item.engine || ''
  editForm.p95 = item.p95 || 0
  editVisible.value = true
}

/** 提交编辑：按类型走 PUT /components 或 PUT /atoms，返回 false 保持弹窗打开 */
async function submitEdit() {
  const name = editForm.name.trim()
  if (!name) {
    Message.warning('名称不能为空')
    return false
  }
  const payload = {
    name,
    category: editForm.category,
    version: editForm.version.trim(),
    description: editForm.description.trim(),
    status: editForm.status,
  }
  try {
    if (editForm.kind === '通用组件') {
      await api.updateComponent(editForm.id, {
        ...payload,
        dependencies: editForm.dependencies
          .split(/[,，]/)
          .map((d) => d.trim())
          .filter(Boolean),
      })
    } else {
      await api.updateAtom(editForm.id, { ...payload, engine: editForm.engine.trim(), p95: editForm.p95 })
    }
    await loadCatalog()
    refreshStats()
    Message.success(`「${name}」已更新`)
    return true
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
    return false
  }
}

/** 删除：二次确认后按类型调用对应删除接口并刷新列表与统计 */
function removeComponent(item: UnifiedComponent) {
  Modal.confirm({
    title: `删除${item.kind}`,
    content: `确认删除「${item.name}」（${item.version}）？删除后不可恢复，引用它的智能体 / 工作流将无法继续调用。`,
    okText: '删除',
    cancelText: '取消',
    okButtonProps: { status: 'danger' },
    onOk: async () => {
      try {
        if (item.kind === '通用组件') await api.deleteComponent(item.id)
        else await api.deleteAtom(item.id)
        await loadCatalog()
        refreshStats()
        Message.success(`「${item.name}」已删除`)
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    },
  })
}

onMounted(() => {
  loadCatalog()
  refreshStats()
})
</script>

<style scoped>
.page-head .sub {
  font-size: 12px;
  color: var(--ink-3);
  margin: 4px 0 0;
}
.filter-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 12px 14px;
}
.filter-bar-sub {
  padding-top: 0;
}
.filter-chip {
  cursor: pointer;
  user-select: none;
}
.filter-chip em {
  font-style: normal;
  opacity: 0.7;
  margin-left: 2px;
}
.kind-chip {
  font-size: 10px;
  padding: 0 6px;
}
.skill-chip {
  font-size: 10px;
  padding: 0 6px;
  margin-left: 4px;
  font-weight: 400;
}
.skill-triggers {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.create-skill {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 16px;
}
.preview-box {
  background: var(--fill-1);
  border-radius: 6px;
  padding: 10px 12px;
  font-family: 'JetBrains Mono', Consolas, monospace;
  font-size: 11.5px;
  line-height: 1.7;
  max-height: 420px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
  margin: 0 0 12px;
}
.comp-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.comp-card {
  padding: 15px 16px;
  display: flex;
  flex-direction: column;
  transition: 0.18s;
}
.comp-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 8px 22px rgba(20, 32, 57, 0.09);
  border-color: var(--primary-3, #94bfff);
}
.comp-title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.comp-title .comp-name {
  font-size: 15px;
  font-weight: 600;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.comp-title > .chip {
  margin-left: auto;
  flex: none;
}
.comp-tags {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
  margin-top: 8px;
}
.comp-name .mono {
  font-weight: 400;
  flex: none;
}
.comp-desc {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.65;
  margin: 8px 0 10px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.engine-row {
  display: flex;
  align-items: center;
  gap: 5px;
  margin-bottom: 10px;
}
.dep-row {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.comp-foot {
  display: flex;
  align-items: center;
  gap: 14px;
  padding-top: 10px;
  border-top: 1px solid var(--line-2);
  font-size: 11px;
  color: var(--ink-3);
}
.comp-foot b {
  color: var(--ink-1);
  font-size: 11.5px;
}
.comp-foot a {
  margin-left: auto;
  font-size: 11.5px;
}
.comp-acts {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}
.comp-acts .arco-btn {
  flex: 1;
  padding-left: 6px;
  padding-right: 6px;
}
.detail-name {
  font-size: 17px;
  font-weight: 600;
}
.detail-desc {
  font-size: 12.5px;
  color: var(--ink-2);
  line-height: 1.75;
  margin: 8px 0 14px;
}
.detail-block {
  margin-bottom: 14px;
}
.detail-label {
  font-size: 12px;
  color: var(--ink-3);
  margin-bottom: 4px;
}
.usage-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}
.usage-item {
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px;
  text-align: center;
}
.usage-item span {
  display: block;
  font-size: 11px;
  color: var(--ink-3);
}
.usage-item b {
  font-size: 14px;
  margin-top: 4px;
  display: block;
}
.test-body {
  padding-bottom: 4px;
}
.code-block {
  margin: 0;
  padding: 12px 14px;
  border-radius: 8px;
  background: var(--fill-1);
  border: 1px solid var(--line-2);
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--ink-2);
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 300px;
  overflow: auto;
}
@media (max-width: 1200px) {
  .comp-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 760px) {
  .comp-grid {
    grid-template-columns: 1fr;
  }
}
</style>
