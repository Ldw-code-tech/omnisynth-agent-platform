<template>
  <div class="govern">
    <div class="page-head">
      <div>
        <h1>治理中心</h1>
        <div class="desc">使用权限 / 管理权限双轨模型 · 最小权限、临时授权、季度复核</div>
      </div>
      <div class="acts">
        <span class="chip primary"><span class="dot"></span>一期治理范围：用户 / 角色 / 数据 / 密钥 / 审计</span>
      </div>
    </div>

    <div class="notice info">
      <icon-info-circle />
      <span>
        平台采用「<b>使用权限</b> + <b>管理权限</b>」双轨模型：使用轨决定能调用哪些智能体与知识，
        管理轨决定能配置哪些资源；两轨独立授予、分别审计，默认最小权限，临时授权到期自动回收。
      </span>
    </div>

    <a-tabs v-model:active-key="activeTab" type="line" class="govern-tabs">
      <!-- 用户与组织：左侧部门树 + 用户表格 -->
      <a-tab-pane key="users" title="用户与组织">
        <div class="user-layout">
          <div class="panel dept-panel">
            <div class="panel-h">
              <b>组织架构</b>
              <span class="small muted">{{ users.length }} 人</span>
            </div>
            <div class="panel-b tight">
              <div class="dept-item" :class="{ active: !deptFilter }" @click="deptFilter = ''">
                <icon-user-group />
                <span class="flex1">全部部门</span>
                <span class="count">{{ users.length }}</span>
              </div>
              <div
                v-for="d in DEPARTMENTS"
                :key="d"
                class="dept-item"
                :class="{ active: deptFilter === d }"
                @click="deptFilter = d"
              >
                <icon-user />
                <span class="flex1">{{ d }}</span>
                <span class="count">{{ countByDept(d) }}</span>
              </div>
            </div>
          </div>

          <div class="panel">
            <div class="panel-h">
              <div class="row gap8">
                <b>用户列表</b>
                <span class="chip">{{ filteredUsers.length }} 人</span>
                <span v-if="deptFilter" class="chip primary">{{ deptFilter }}</span>
              </div>
              <a-input v-model="userKw" size="small" placeholder="搜索姓名 / 账号" allow-clear style="width: 210px">
                <template #prefix><icon-search /></template>
              </a-input>
            </div>
            <a-table :data="filteredUsers" :pagination="false" row-key="id">
              <template #columns>
                <a-table-column title="姓名" data-index="name" :width="110">
                  <template #cell="{ record }"><b>{{ record.name }}</b></template>
                </a-table-column>
                <a-table-column title="账号" data-index="account" :width="130">
                  <template #cell="{ record }"><span class="mono">{{ record.account }}</span></template>
                </a-table-column>
                <a-table-column title="部门" data-index="department" :width="130" />
                <a-table-column title="角色" :width="130">
                  <template #cell="{ record }">
                    <span class="chip primary">{{ roleName(record.role) }}</span>
                  </template>
                </a-table-column>
                <a-table-column title="状态" :width="90">
                  <template #cell="{ record }">
                    <span class="chip" :class="record.status === '启用' ? 'success' : 'danger'">
                      <span class="dot"></span>{{ record.status }}
                    </span>
                  </template>
                </a-table-column>
                <a-table-column title="最后登录" data-index="lastLogin" :width="160" />
                <a-table-column title="操作" :width="100">
                  <template #cell="{ record }">
                    <a-button
                      size="mini"
                      :status="record.status === '启用' ? 'danger' : 'success'"
                      @click="toggleUser(record.id)"
                    >
                      {{ record.status === '启用' ? '禁用' : '启用' }}
                    </a-button>
                  </template>
                </a-table-column>
              </template>
            </a-table>
          </div>
        </div>
      </a-tab-pane>

      <!-- 角色权限：双轨权限卡片 -->
      <a-tab-pane key="roles" title="角色权限">
        <div class="role-notes">
          <div class="note-card">
            <icon-lock />
            <div><b>最小权限</b><span>默认仅授予岗位必需能力，新增权限需走审批。</span></div>
          </div>
          <div class="note-card">
            <icon-safe />
            <div><b>临时授权</b><span>项目制授权需设定有效期，到期自动回收权限。</span></div>
          </div>
          <div class="note-card">
            <icon-refresh />
            <div><b>季度复核</b><span>每季度由 Owner 复核角色成员与权限范围并留痕。</span></div>
          </div>
        </div>

        <div class="role-grid">
          <div v-for="r in roles" :key="r.key" class="panel role-card">
            <div class="role-head">
              <div class="role-ic"><icon-lock /></div>
              <div class="flex1">
                <b>{{ r.name }}</b>
                <div class="small muted">{{ r.description }}</div>
              </div>
              <span class="chip">{{ roleUserCount(r.key) }} 人</span>
            </div>
            <div class="role-body">
              <div class="perm-col">
                <div class="perm-title"><span class="chip success">使用权限</span></div>
                <div class="perm-tags">
                  <span v-for="p in r.usage" :key="p" class="chip">{{ p }}</span>
                </div>
              </div>
              <div class="perm-col">
                <div class="perm-title"><span class="chip warning">管理权限</span></div>
                <div v-if="r.manage.length" class="perm-tags">
                  <span v-for="p in r.manage" :key="p" class="chip">{{ p }}</span>
                </div>
                <div v-else class="small muted">无管理权限 · 纯使用角色</div>
              </div>
            </div>
          </div>
        </div>
      </a-tab-pane>

      <!-- 数据分级：四级可见范围与模型可用性 -->
      <a-tab-pane key="data" title="数据分级">
        <div class="level-grid">
          <div v-for="l in DATA_LEVELS" :key="l.level" class="panel level-card" :class="l.cls">
            <div class="level-head">
              <b>{{ l.level }}</b>
              <span class="chip" :class="l.chipCls">{{ l.scope }}</span>
            </div>
            <div class="level-row">
              <span class="level-k">可调用模型</span>
              <span class="level-v" :class="{ danger: l.level === '机密' || l.level === '绝密' }">{{ l.models }}</span>
            </div>
            <div class="level-row">
              <span class="level-k">可见范围</span>
              <span class="level-v">{{ l.visible }}</span>
            </div>
            <p class="level-note">{{ l.note }}</p>
          </div>
        </div>
        <div class="notice warn mt16">
          <icon-exclamation-circle />
          机密数据仅允许私有化部署模型处理，禁止进入公有云模型上下文；绝密数据默认不出域，仅支持本地知识库闭环检索。
        </div>
      </a-tab-pane>

      <!-- 密钥管理：值一律掩码，仅展示轮换信息 -->
      <a-tab-pane key="secrets" title="密钥管理">
        <div class="panel">
          <div class="panel-h">
            <b>平台凭据</b>
            <span class="small muted">密钥明文不落前端，轮换经审批流下发</span>
          </div>
          <a-table :data="secrets" :pagination="false" row-key="id">
            <template #columns>
              <a-table-column title="名称" data-index="name" :width="190">
                <template #cell="{ record }"><b>{{ record.name }}</b></template>
              </a-table-column>
              <a-table-column title="类型" data-index="type" :width="130" />
              <a-table-column title="凭据值" :width="220">
                <template #cell="{ record }"><span class="mono muted">{{ record.masked }}</span></template>
              </a-table-column>
              <a-table-column title="轮换周期" data-index="cycle" :width="120" />
              <a-table-column title="上次轮换" data-index="lastRotated" :width="150" />
              <a-table-column title="状态" :width="110">
                <template #cell="{ record }">
                  <span class="chip" :class="secretStatusClass(record.status)">
                    <span class="dot"></span>{{ record.status }}
                  </span>
                </template>
              </a-table-column>
              <a-table-column title="操作" :width="90">
                <template #cell="{ record }">
                  <a-button size="mini" @click="rotateSecret(record)">
                    <template #icon><icon-refresh /></template>轮换
                  </a-button>
                </template>
              </a-table-column>
            </template>
          </a-table>
        </div>
      </a-tab-pane>

      <!-- 敏感词库：标签云 + 统计表，新增仅本地 -->
      <a-tab-pane key="words" title="敏感词库">
        <div class="word-layout">
          <div class="panel">
            <div class="panel-h">
              <b>分类标签云</b>
              <a-link @click="openWordModal"><icon-plus /> 新增词条</a-link>
            </div>
            <div class="panel-b">
              <div class="tag-cloud">
                <span
                  v-for="c in wordCategories"
                  :key="c.category"
                  class="word-tag"
                  :class="{ active: activeWordCat === c.category }"
                  @click="activeWordCat = c.category"
                >
                  {{ c.category }} <b>{{ c.count }}</b>
                </span>
              </div>
              <div class="cloud-words mt12">
                <span v-for="t in currentWords" :key="t" class="chip">{{ t }}</span>
                <span v-if="!currentWords.length" class="small muted">点击上方分类查看词条</span>
              </div>
            </div>
          </div>

          <div class="panel">
            <div class="panel-h">
              <b>词库统计</b>
              <span class="small muted">命中次数按近 30 日统计</span>
            </div>
            <a-table :data="wordCategories" :pagination="false" row-key="category">
              <template #columns>
                <a-table-column title="类别" data-index="category" :width="160">
                  <template #cell="{ record }"><b>{{ record.category }}</b></template>
                </a-table-column>
                <a-table-column title="词条数" :width="110">
                  <template #cell="{ record }"><span class="mono">{{ record.count }}</span></template>
                </a-table-column>
                <a-table-column title="命中次数" :width="110">
                  <template #cell="{ record }"><span class="mono">{{ record.hits }}</span></template>
                </a-table-column>
                <a-table-column title="操作" :width="90">
                  <template #cell="{ record }">
                    <a-link @click="activeWordCat = record.category">查看</a-link>
                  </template>
                </a-table-column>
              </template>
            </a-table>
          </div>
        </div>
      </a-tab-pane>

      <!-- 审计日志：多条件筛选 + 结果 chip + 导出 -->
      <a-tab-pane key="audits" title="审计日志">
        <div class="panel mb16">
          <div class="panel-b audit-filter">
            <a-select v-model="auditFilter.actor" placeholder="全部操作人" allow-clear style="width: 150px">
              <a-option v-for="a in actorOptions" :key="a" :value="a">{{ a }}</a-option>
            </a-select>
            <a-select v-model="auditFilter.resourceType" placeholder="全部资源类型" allow-clear style="width: 150px">
              <a-option v-for="t in RESOURCE_TYPES" :key="t" :value="t">{{ t }}</a-option>
            </a-select>
            <a-select v-model="auditFilter.result" placeholder="全部结果" allow-clear style="width: 130px">
              <a-option value="成功">成功</a-option>
              <a-option value="失败">失败</a-option>
              <a-option value="拒绝">拒绝</a-option>
            </a-select>
            <a-input v-model="auditFilter.kw" placeholder="搜索动作 / 资源 / 详情" allow-clear style="width: 240px">
              <template #prefix><icon-search /></template>
            </a-input>
            <a-button @click="resetAuditFilter">
              <template #icon><icon-refresh /></template>重置
            </a-button>
            <span class="small muted" style="margin-left: auto">共 {{ filteredAudits.length }} 条</span>
            <a-button type="primary" @click="exportAudits">
              <template #icon><icon-download /></template>导出
            </a-button>
          </div>
        </div>

        <div class="panel">
          <a-table :data="filteredAudits" :pagination="false" row-key="id">
            <template #columns>
              <a-table-column title="时间" data-index="time" :width="150" />
              <a-table-column title="操作人" data-index="actor" :width="100" />
              <a-table-column title="动作" data-index="action" :width="130" />
              <a-table-column title="资源" :width="220">
                <template #cell="{ record }">
                  <b>{{ record.resource }}</b>
                  <div class="small muted">{{ record.resourceType }}</div>
                </template>
              </a-table-column>
              <a-table-column title="结果" :width="90">
                <template #cell="{ record }">
                  <span class="chip" :class="auditResultClass(record.result)">
                    <span class="dot"></span>{{ record.result }}
                  </span>
                </template>
              </a-table-column>
              <a-table-column title="IP" :width="120">
                <template #cell="{ record }"><span class="mono small">{{ record.ip }}</span></template>
              </a-table-column>
              <a-table-column title="详情" data-index="detail" />
            </template>
          </a-table>
        </div>
      </a-tab-pane>

      <!-- 风险看板：指标卡 + 趋势图 + 事件列表 -->
      <a-tab-pane key="risk" title="风险看板">
        <div class="stats">
          <div v-for="m in riskMetrics" :key="m.label" class="stat-card">
            <div class="k">
              {{ m.label }}
              <div class="stat-icon" :style="{ background: m.bg, color: m.color }">
                <component :is="m.icon" />
              </div>
            </div>
            <div class="v">{{ m.value }}<small>{{ m.unit }}</small></div>
            <div class="d" :style="{ color: m.danger ? 'var(--danger)' : 'var(--success)' }">{{ m.desc }}</div>
          </div>
        </div>

        <div class="risk-layout">
          <div class="panel">
            <div class="panel-h">
              <b>近 7 日风险趋势</b>
              <span class="small muted">越权拦截 / 异常调用</span>
            </div>
            <div class="panel-b">
              <BaseChart :option="riskTrendOption" height="252px" />
            </div>
          </div>

          <div class="panel">
            <div class="panel-h">
              <b>风险事件</b>
              <span class="chip danger">{{ pendingRiskCount }} 条待处理</span>
            </div>
            <div class="panel-b tight">
              <div v-for="e in riskEvents" :key="e.id" class="risk-item">
                <span class="chip" :class="e.level === '高' ? 'danger' : 'warning'">{{ e.level }}风险</span>
                <div class="flex1">
                  <b>{{ e.type }} · {{ e.resource }}</b>
                  <span>{{ e.time }} · {{ e.actor }} · {{ e.status }}</span>
                </div>
              </div>
            </div>
          </div>
        </div>
      </a-tab-pane>
    </a-tabs>

    <!-- 新增敏感词条：一期仅保存本地草稿 -->
    <a-modal v-model:visible="wordVisible" title="新增敏感词条" :width="520" @ok="submitWord">
      <a-form :model="wordForm" layout="vertical">
        <a-form-item label="分类" required>
          <a-input v-model="wordForm.category" placeholder="输入已有分类或新建分类，例如：商业秘密" />
        </a-form-item>
        <a-form-item label="词条" required>
          <a-textarea v-model="wordForm.terms" :rows="4" placeholder="多个词条用逗号或换行分隔" />
        </a-form-item>
      </a-form>
      <div class="small muted">一期边界：词条仅保存在本地草稿，发布需经治理审批后同步至运行引擎。</div>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 治理中心
 * 用户场景：管理员/审计员在同一页面完成用户与角色治理、数据分级核验、密钥轮换、
 * 敏感词维护、审计检索与风险巡检。
 * 开发逻辑：用户/角色/审计数据来自 api；密钥、词库、风险事件为一期前端演示数据，
 * 真实环境分别对接 KMS、内容安全服务与 SIEM。
 * 一期边界：敏感词新增仅本地生效，密钥轮换仅提交模拟审批，不接触真实明文。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import type { EChartsOption } from 'echarts'
import {
  IconCheckCircle, IconDownload, IconExclamationCircle, IconInfoCircle, IconLock,
  IconPlus, IconRefresh, IconSafe, IconSearch, IconUser, IconUserGroup
} from '@arco-design/web-vue/es/icon'
import BaseChart from '@/components/BaseChart.vue'
import { api } from '@/api'
import type { AuditLog, Role, RoleKey, User } from '@/types'

/* ============ 用户与组织 ============ */
const DEPARTMENTS = ['董事会', '办公室', '信息技术部', '法务部', '人力资源部', '客户服务部', '审计部']

const activeTab = ref('users')
const users = ref<User[]>([])
const roles = ref<Role[]>(api.roles())
const deptFilter = ref('')
const userKw = ref('')

const filteredUsers = computed(() => {
  const kw = userKw.value.trim()
  return users.value.filter(u => {
    if (deptFilter.value && u.department !== deptFilter.value) return false
    if (kw && !(u.name + u.account).includes(kw)) return false
    return true
  })
})

function countByDept(dept: string) {
  return users.value.filter(u => u.department === dept).length
}

function roleName(key: RoleKey) {
  return roles.value.find(r => r.key === key)?.name || key
}

function roleUserCount(key: RoleKey) {
  return users.value.filter(u => u.role === key).length
}

async function toggleUser(id: string) {
  users.value = await api.toggleUser(id)
  const target = users.value.find(u => u.id === id)
  Message.success(target?.status === '启用' ? '账号已启用' : '账号已禁用，当前会话将失效')
}

/* ============ 数据分级 ============ */
const DATA_LEVELS = [
  {
    level: '公开', cls: 'lv-public', chipCls: 'success', scope: '全员 / 可对外',
    models: '公有云模型（境内节点）',
    visible: '全员可见，可用于对外宣传与公开问答',
    note: '允许进入模型微调与评测数据集，输出前做基础校验。'
  },
  {
    level: '内部', cls: 'lv-internal', chipCls: 'primary', scope: '本组织',
    models: '公有云模型 + 私有化模型',
    visible: '本组织员工，按部门/角色可见',
    note: '默认脱敏后使用，禁止整体导出到外部系统。'
  },
  {
    level: '机密', cls: 'lv-secret', chipCls: 'warning', scope: '授权岗位',
    models: '仅私有化部署模型',
    visible: '按项目授权，最小可见范围',
    note: '禁止调用公有云模型，检索结果需带引用并全程留痕。'
  },
  {
    level: '绝密', cls: 'lv-top', chipCls: 'danger', scope: '指定人员',
    models: '私有化模型 + 本地知识库闭环',
    visible: '仅指定人员，禁止跨部门共享',
    note: '数据不出域，不进入任何在线模型上下文，操作双人复核。'
  }
]

/* ============ 密钥管理 ============ */
interface SecretItem {
  id: string
  name: string
  type: string
  masked: string
  cycle: string
  lastRotated: string
  status: '正常' | '即将过期' | '已过期'
}

const secrets = ref<SecretItem[]>([
  { id: 'sk-1', name: '企业微信消息服务', type: 'API Key', masked: 'wx-••••••••••••3f9a', cycle: '90 天', lastRotated: '2026-10-08', status: '正常' },
  { id: 'sk-2', name: '会议系统 OAuth2', type: 'OAuth2 Client', masked: 'mt-••••••••••••a71c', cycle: '180 天', lastRotated: '2026-06-20', status: '即将过期' },
  { id: 'sk-3', name: 'OA 审批回调签名', type: 'HMAC Secret', masked: 'oa-••••••••••••0d82', cycle: '90 天', lastRotated: '2026-11-15', status: '正常' },
  { id: 'sk-4', name: 'CRM mTLS 证书', type: 'mTLS 证书', masked: 'crm-••••••••••f5e1', cycle: '365 天', lastRotated: '2025-12-01', status: '已过期' },
  { id: 'sk-5', name: '模型网关访问令牌', type: 'Bearer Token', masked: 'gw-••••••••••••7b40', cycle: '30 天', lastRotated: '2026-12-01', status: '正常' }
])

function secretStatusClass(status: SecretItem['status']) {
  if (status === '正常') return 'success'
  if (status === '即将过期') return 'warning'
  return 'danger'
}

function rotateSecret(item: SecretItem) {
  item.lastRotated = '刚刚'
  item.status = '正常'
  Message.success(`已提交「${item.name}」轮换申请，新凭据将在审批通过后下发`)
}

/* ============ 敏感词库 ============ */
interface WordCategory {
  category: string
  count: number
  hits: number
  terms: string[]
}

const wordCategories = ref<WordCategory[]>([
  { category: '政治敏感', count: 128, hits: 0, terms: ['示例词条 A', '示例词条 B', '示例词条 C'] },
  { category: '商业秘密', count: 86, hits: 12, terms: ['未公开报价', '客户名单', '内部成本', '并购意向'] },
  { category: '个人信息', count: 64, hits: 28, terms: ['身份证号', '手机号', '家庭住址', '银行卡号'] },
  { category: '辱骂低俗', count: 152, hits: 6, terms: ['示例词条 D', '示例词条 E'] },
  { category: '违规导流', count: 43, hits: 3, terms: ['私加微信', '站外链接', '代开发票'] }
])

const activeWordCat = ref('商业秘密')
const wordVisible = ref(false)
const wordForm = reactive({ category: '', terms: '' })

const currentWords = computed(
  () => wordCategories.value.find(c => c.category === activeWordCat.value)?.terms || []
)

function openWordModal() {
  wordForm.category = ''
  wordForm.terms = ''
  wordVisible.value = true
}

function submitWord() {
  const category = wordForm.category.trim()
  const terms = wordForm.terms
    .split(/[,，\n]/)
    .map(t => t.trim())
    .filter(Boolean)

  if (!category || !terms.length) {
    Message.warning('请填写分类与至少一个词条')
    return
  }

  const existed = wordCategories.value.find(c => c.category === category)
  if (existed) {
    existed.count += terms.length
    existed.terms.unshift(...terms)
  } else {
    wordCategories.value.unshift({ category, count: terms.length, hits: 0, terms })
  }
  activeWordCat.value = category
  wordVisible.value = false
  Message.success('词条已保存到本地草稿，发布后生效')
}

/* ============ 审计日志 ============ */
const RESOURCE_TYPES: AuditLog['resourceType'][] = ['智能体', '工作流', '知识库', '模型', '密钥', '用户', 'MCP服务']
const audits = ref<AuditLog[]>([])
const auditFilter = reactive({ actor: '', resourceType: '', result: '', kw: '' })

const actorOptions = computed(() => [...new Set(audits.value.map(a => a.actor))])

const filteredAudits = computed(() => {
  const kw = auditFilter.kw.trim()
  return audits.value.filter(a => {
    if (auditFilter.actor && a.actor !== auditFilter.actor) return false
    if (auditFilter.resourceType && a.resourceType !== auditFilter.resourceType) return false
    if (auditFilter.result && a.result !== auditFilter.result) return false
    if (kw && !(a.action + a.resource + a.detail).includes(kw)) return false
    return true
  })
})

function auditResultClass(result: AuditLog['result']) {
  return result === '成功' ? 'success' : 'danger'
}

function resetAuditFilter() {
  auditFilter.actor = ''
  auditFilter.resourceType = ''
  auditFilter.result = ''
  auditFilter.kw = ''
}

function exportAudits() {
  Message.success(`已按当前筛选结果（${filteredAudits.value.length} 条）创建导出任务，文件将发送至当前账号邮箱`)
}

/* ============ 风险看板 ============ */
const RISK_TREND = [
  { date: '11-28', block: 4, anomaly: 2 },
  { date: '11-29', block: 6, anomaly: 3 },
  { date: '11-30', block: 3, anomaly: 1 },
  { date: '12-01', block: 8, anomaly: 4 },
  { date: '12-02', block: 5, anomaly: 2 },
  { date: '12-03', block: 9, anomaly: 5 },
  { date: '12-04', block: 6, anomaly: 3 }
]

const riskMetrics = computed(() => [
  { label: '越权拦截', value: 18, unit: '次', desc: '较上周 -12%', danger: false, icon: IconSafe, bg: '#e8f3ff', color: '#165dff' },
  { label: '异常调用', value: 7, unit: '次', desc: '较上周 +2 次，需关注', danger: true, icon: IconExclamationCircle, bg: '#ffece8', color: '#f53f3f' },
  { label: '敏感数据访问', value: 32, unit: '次', desc: '全部为授权访问', danger: false, icon: IconLock, bg: '#fff7e8', color: '#ff7d00' },
  { label: '未确认高风险动作', value: 3, unit: '项', desc: '已阻断，等待人工确认', danger: true, icon: IconCheckCircle, bg: '#f5e8ff', color: '#722ed1' }
])

const riskTrendOption = computed<EChartsOption>(() => ({
  grid: { top: 28, left: 8, right: 12, bottom: 4, containLabel: true },
  tooltip: { trigger: 'axis' },
  legend: {
    right: 0, top: 0, itemWidth: 10, itemHeight: 10,
    textStyle: { color: '#86909c', fontSize: 11 }
  },
  xAxis: {
    type: 'category',
    data: RISK_TREND.map(d => d.date),
    axisLine: { lineStyle: { color: '#e5e6eb' } },
    axisLabel: { color: '#86909c', fontSize: 11 }
  },
  yAxis: {
    type: 'value',
    splitLine: { lineStyle: { color: '#f2f3f5' } },
    axisLabel: { color: '#86909c', fontSize: 11 }
  },
  series: [
    {
      name: '越权拦截',
      type: 'bar',
      barWidth: 14,
      data: RISK_TREND.map(d => d.block),
      itemStyle: { color: '#165dff', borderRadius: [4, 4, 0, 0] }
    },
    {
      name: '异常调用',
      type: 'line',
      smooth: true,
      symbol: 'circle',
      symbolSize: 6,
      data: RISK_TREND.map(d => d.anomaly),
      itemStyle: { color: '#f53f3f' },
      lineStyle: { width: 2 }
    }
  ]
}))

interface RiskEvent {
  id: string
  time: string
  type: string
  actor: string
  resource: string
  level: '高' | '中' | '低'
  status: '待处理' | '已阻断'
}

const riskEvents: RiskEvent[] = [
  { id: 'r-1', time: '09:42', type: '越权访问', actor: '未知账号', resource: '合同模板与条款库', level: '高', status: '已阻断' },
  { id: 'r-2', time: '09:18', type: '异常调用频率', actor: '服务账号', resource: '文档检索与编辑服务', level: '中', status: '待处理' },
  { id: 'r-3', time: '08:56', type: '敏感数据访问', actor: '张敏', resource: '客户信息知识库', level: '中', status: '待处理' },
  { id: 'r-4', time: '08:12', type: '高风险动作未确认', actor: '系统', resource: '合同用印流程', level: '高', status: '待处理' }
]

const pendingRiskCount = computed(() => riskEvents.filter(e => e.status === '待处理').length)

onMounted(async () => {
  users.value = await api.listUsers()
  audits.value = await api.listAudits()
})
</script>

<style scoped>
/* 用户与组织：部门树 + 表格双栏 */
.user-layout { display: grid; grid-template-columns: 236px minmax(0, 1fr); gap: 16px; align-items: start; }
.dept-item {
  display: flex; align-items: center; gap: 8px; padding: 8px 9px;
  border-radius: 6px; cursor: pointer; font-size: 12.5px; color: var(--ink-2);
}
.dept-item:hover { background: #f7f8fa; }
.dept-item.active { background: var(--brand-bg); color: var(--brand); font-weight: 600; }
.dept-item .count { font-size: 10.5px; color: var(--ink-3); }
.dept-item.active .count { color: var(--brand); }

/* 角色权限 */
.role-notes { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; margin-bottom: 14px; }
.note-card {
  display: flex; gap: 10px; align-items: flex-start; padding: 12px 14px;
  background: #fff; border: 1px solid var(--line); border-radius: var(--radius); box-shadow: var(--shadow);
  font-size: 16px; color: var(--brand);
}
.note-card div { display: flex; flex-direction: column; gap: 3px; }
.note-card b { font-size: 13px; color: var(--ink-1); }
.note-card span { font-size: 11.5px; color: var(--ink-3); line-height: 1.6; }
.role-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.role-card { padding: 0; overflow: hidden; }
.role-head { display: flex; align-items: flex-start; gap: 10px; padding: 14px 16px; border-bottom: 1px solid var(--line-2); }
.role-ic {
  width: 34px; height: 34px; border-radius: 9px; flex: 0 0 34px;
  display: flex; align-items: center; justify-content: center;
  background: var(--brand-bg); color: var(--brand); font-size: 16px;
}
.role-head b { font-size: 14px; }
.role-body { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; padding: 14px 16px; }
.perm-col { min-width: 0; }
.perm-title { margin-bottom: 8px; }
.perm-tags { display: flex; flex-wrap: wrap; gap: 5px; }

/* 数据分级 */
.level-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.level-card { padding: 0; overflow: hidden; border-top-width: 3px; }
.level-card.lv-public { border-top-color: #00b42a; }
.level-card.lv-internal { border-top-color: #165dff; }
.level-card.lv-secret { border-top-color: #ff7d00; }
.level-card.lv-top { border-top-color: #f53f3f; }
.level-head { display: flex; align-items: center; justify-content: space-between; padding: 12px 14px 8px; }
.level-head b { font-size: 15px; }
.level-row { display: flex; flex-direction: column; gap: 2px; padding: 6px 14px; }
.level-k { font-size: 11px; color: var(--ink-3); }
.level-v { font-size: 12px; color: var(--ink-2); line-height: 1.6; }
.level-v.danger { color: var(--danger); font-weight: 600; }
.level-note { margin: 6px 14px 14px; padding-top: 8px; border-top: 1px dashed var(--line); font-size: 11px; color: var(--ink-3); line-height: 1.65; }

/* 敏感词库 */
.word-layout { display: grid; grid-template-columns: 340px minmax(0, 1fr); gap: 16px; align-items: start; }
.tag-cloud { display: flex; flex-wrap: wrap; gap: 8px; }
.word-tag {
  display: inline-flex; align-items: center; gap: 6px;
  padding: 6px 12px; border-radius: 8px; cursor: pointer;
  border: 1px solid var(--line); background: #fafbfc; font-size: 12.5px; color: var(--ink-2);
}
.word-tag:hover { border-color: #b9d3ff; }
.word-tag.active { background: var(--brand-bg); border-color: transparent; color: var(--brand); font-weight: 600; }
.word-tag b { font-size: 11px; color: var(--ink-3); }
.word-tag.active b { color: var(--brand); }
.cloud-words { display: flex; flex-wrap: wrap; gap: 5px; }

/* 审计筛选 */
.audit-filter { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; padding: 12px 14px; }

/* 风险看板 */
.risk-layout { display: grid; grid-template-columns: minmax(0, 1.5fr) minmax(0, 1fr); gap: 16px; align-items: start; }
.risk-item { display: flex; align-items: center; gap: 10px; padding: 10px 8px; border-bottom: 1px solid var(--line-2); }
.risk-item:last-child { border-bottom: none; }
.risk-item b { display: block; font-size: 12.5px; }
.risk-item span { font-size: 11px; color: var(--ink-3); }

@media (max-width: 1200px) {
  .user-layout, .word-layout, .risk-layout { grid-template-columns: 1fr; }
  .role-grid { grid-template-columns: 1fr; }
  .level-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
